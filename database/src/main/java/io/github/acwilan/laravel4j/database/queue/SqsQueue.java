package io.github.acwilan.laravel4j.database.queue;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.acwilan.laravel4j.database.queue.PostgresQueue.Job;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * A standard Amazon SQS queue with a PostgreSQL journal in
 * {@code laravel4j_sqs_failures}. Provision the queue and journal table before
 * use. Polling uses SQS receive counts for attempt tracking and visibility
 * timeouts for leases and retry delays. These durations round up to whole
 * seconds and are capped at 12 hours. SQS queue counts are approximate.
 *
 * Archival writes the journal before deleting the SQS message. Retrying
 * sends a new message while marking the journal entry retried. PostgreSQL
 * and SQS settle independently, so an interruption or partial failure can
 * lead to redelivery. Use idempotent handlers.
 */
public final class SqsQueue implements QueueBackend {
    private static final long MAX_VISIBILITY_MILLIS = Duration.ofHours(12).toMillis();
    private static final ObjectMapper JSON = new ObjectMapper();

    private final SqsClient client;
    private final String queueUrl;
    private final DSLContext sql;

    /**
     * Creates an adapter using caller-managed resources.
     *
     * @param client SQS client configured for the queue
     * @param queueUrl URL of a standard SQS queue
     * @param sql PostgreSQL context with access to the failed-job journal
     * @throws IllegalArgumentException if the queue URL is blank or identifies a FIFO queue
     */
    public SqsQueue(SqsClient client, String queueUrl, DSLContext sql) {
        if (queueUrl.isBlank() || queueUrl.endsWith(".fifo")) {
            throw new IllegalArgumentException("A standard SQS queue URL is required.");
        }
        this.client = Objects.requireNonNull(client);
        this.queueUrl = queueUrl;
        this.sql = Objects.requireNonNull(sql);
    }

    /** {@inheritDoc} */
    @Override
    public UUID dispatch(String type, String payload, int maxAttempts, Duration backoff) {
        long millis = QueueBackend.validateDispatch(type, payload, maxAttempts, backoff);
        visibilitySeconds(millis);
        UUID id = UUID.randomUUID();
        send(new Envelope(id, type, payload, maxAttempts, millis));
        return id;
    }

    /** {@inheritDoc} */
    @Override
    public QueueStatus status() {
        var attributes = client.getQueueAttributes(request -> request.queueUrl(queueUrl).attributeNames(
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED)).attributes();
        long failed = sql.fetchSingle("""
                SELECT count(*) AS failed FROM laravel4j_sqs_failures WHERE queue_url = ? AND retried_at IS NULL
                """, queueUrl).get("failed", Long.class);
        return new QueueStatus(count(attributes.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES)),
                count(attributes.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE)),
                count(attributes.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED)), failed, true);
    }

    /** {@inheritDoc} */
    @Override
    public List<FailedJob> failedJobs(int limit) {
        return sql.fetch("""
                SELECT * FROM laravel4j_sqs_failures WHERE queue_url = ? AND retried_at IS NULL
                ORDER BY failed_at DESC, message_id LIMIT ?
                """, queueUrl, QueueBackend.validateLimit(limit)).map(SqsQueue::failedJob);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<FailedJob> failedJob(UUID id) {
        return sql.fetchOptional("""
                SELECT * FROM laravel4j_sqs_failures WHERE queue_url = ? AND id = ? AND retried_at IS NULL
                """, queueUrl, id).map(SqsQueue::failedJob);
    }

    /** {@inheritDoc} */
    @Override
    public boolean retry(UUID id) {
        return sql.transactionResult(configuration -> {
            var row = DSL.using(configuration).fetchOptional("""
                    UPDATE laravel4j_sqs_failures SET retried_at = statement_timestamp()
                    WHERE queue_url = ? AND id = ? AND retried_at IS NULL
                    RETURNING *
                    """, queueUrl, id);
            row.map(SqsQueue::envelope).ifPresent(this::send);
            return row.isPresent();
        });
    }

    /** {@inheritDoc} */
    @Override
    public Poll poll(long leaseMillis) {
        if (leaseMillis < 1) {
            throw new IllegalArgumentException("Lease must be at least one millisecond.");
        }
        int visibility = visibilitySeconds(leaseMillis);
        long started = System.nanoTime();
        var messages = client.receiveMessage(request -> request.queueUrl(queueUrl)
                .maxNumberOfMessages(1).waitTimeSeconds(0).visibilityTimeout(visibility)
                .attributeNamesWithStrings(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT.toString())).messages();
        if (messages.isEmpty()) {
            return new Poll(Optional.empty(), false);
        }

        var message = messages.getFirst();
        var envelope = decode(message.body());
        int attempt = Integer.parseInt(message.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT));
        var reservation = new SqsReservation(envelope, attempt, message.messageId(), message.receiptHandle(),
                started + TimeUnit.SECONDS.toNanos(visibility));
        if (attempt > envelope.maxAttempts()) {
            reservation.fail("Final attempt lease expired");
            return new Poll(Optional.empty(), true);
        }
        return new Poll(Optional.of(reservation), false);
    }

    private static int visibilitySeconds(long millis) {
        if (millis > MAX_VISIBILITY_MILLIS) {
            throw new IllegalArgumentException("SQS lease and backoff are limited to 12 hours.");
        }
        return (int) Math.ceilDiv(millis, 1000);
    }

    private static long count(String value) {
        return value == null ? 0 : Long.parseLong(value);
    }

    private static Envelope decode(String body) {
        try {
            return JSON.readValue(body, Envelope.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not decode the SQS job.");
        }
    }

    private static Envelope envelope(Record row) {
        return new Envelope(row.get("id", UUID.class), row.get("job_type", String.class),
                row.get("payload", String.class), row.get("max_attempts", Integer.class), row.get("backoff_ms", Long.class));
    }

    private static FailedJob failedJob(Record row) {
        var envelope = envelope(row);
        return new FailedJob(envelope.id(), envelope.type(), envelope.payload(), envelope.maxAttempts(),
                row.get("error", String.class), row.get("failed_at", OffsetDateTime.class).toInstant());
    }

    private void send(Envelope envelope) {
        String body;
        try {
            body = JSON.writeValueAsString(envelope);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not encode the SQS job.");
        }
        client.sendMessage(request -> request.queueUrl(queueUrl).messageBody(body));
    }

    /** The job metadata and payload serialized to SQS. */
    private record Envelope(UUID id, String type, String payload, int maxAttempts, long backoffMillis) {}

    /** An SQS receipt used to acknowledge or retry a leased job. */
    private final class SqsReservation implements Reservation {
        private final Envelope envelope;
        private final Job job;
        private final String messageId;
        private final String receipt;
        private final long deadline;
        private boolean settled;

        private SqsReservation(Envelope envelope, int attempt, String messageId, String receipt, long deadline) {
            this.envelope = envelope;
            job = new Job(envelope.id(), envelope.type(), envelope.payload(), attempt);
            this.messageId = messageId;
            this.receipt = receipt;
            this.deadline = deadline;
        }

        @Override
        public Job job() {
            return job;
        }

        @Override
        public synchronized void complete() {
            if (!settled && leaseIsCurrent()) {
                client.deleteMessage(request -> request.queueUrl(queueUrl).receiptHandle(receipt));
                settled = true;
            }
        }

        @Override
        public synchronized void fail(String error) {
            if (settled || !leaseIsCurrent()) {
                return;
            }
            if (job.attempt() < envelope.maxAttempts()) {
                client.changeMessageVisibility(request -> request.queueUrl(queueUrl).receiptHandle(receipt)
                        .visibilityTimeout(visibilitySeconds(envelope.backoffMillis())));
                settled = true;
                return;
            }

            sql.execute("""
                    INSERT INTO laravel4j_sqs_failures (queue_url, message_id, id, job_type, payload, max_attempts,
                                                      backoff_ms, error)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                    """, queueUrl, messageId, job.id(), job.type(), job.payload(), envelope.maxAttempts(),
                    envelope.backoffMillis(), error);
            complete();
        }

        private boolean leaseIsCurrent() {
            return deadline - System.nanoTime() > 0;
        }
    }
}
