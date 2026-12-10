import { Deferred, Head, Link, router } from '@inertiajs/react';
import { useState } from 'react';

export type Task = {
    id: string;
    title: string;
    completed: boolean;
};

type Props = {
    taskCount?: number;
    tasks: (Task & { createdAt: string | null })[];
    pageNumber: number;
    hasNextPage: boolean;
    csrfToken: string;
};

export default function Index({ taskCount, tasks, pageNumber, hasNextPage, csrfToken }: Props) {
    const [deleting, setDeleting] = useState<string | null>(null);

    function remove(task: Task) {
        router.delete(`/tasks/${task.id}`, {
            headers: { 'X-CSRF-Token': csrfToken },
            preserveScroll: true,
            onStart: () => setDeleting(task.id),
            onFinish: () => setDeleting(null),
        });
    }

    return (
        <main className="page">
            <Head title="Tasks" />
            <header className="page-header">
                <h1>Tasks</h1>
                <div className="row-actions">
                    <Link className="button primary" href="/tasks/new">New task</Link>
                    <Link href="/email-status">Email verification</Link>
                    <button type="button" onClick={() => router.post('/sign-out', {}, {
                        headers: { 'X-CSRF-Token': csrfToken },
                    })}>Sign out</button>
                </div>
            </header>
            <Deferred data="taskCount" fallback={<p>Loading task count…</p>}>
                <div className="row-actions">
                    <span>Total tasks: {taskCount}</span>
                    <button type="button" onClick={() => router.reload({ only: ['taskCount'] })}>
                        Refresh task count
                    </button>
                </div>
            </Deferred>
            {tasks.length === 0 ? (
                <p className="panel empty">No tasks yet.</p>
            ) : (
                <ul className="panel task-list" aria-label="Tasks">
                    {tasks.map((task) => (
                        <li key={task.id} className="task-row">
                            <div className="task-label">
                                <span className="task-title">{task.title}</span>
                                <span className={task.completed ? 'status completed' : 'status'}>
                                    {task.completed ? 'Completed' : 'Open'}
                                </span>
                                {task.createdAt && (
                                    <time dateTime={task.createdAt}>
                                        {task.createdAt.slice(0, 10)}
                                    </time>
                                )}
                            </div>
                            <div className="row-actions">
                                <Link href={`/tasks/${task.id}/edit`} aria-label={`Edit ${task.title}`}>Edit</Link>
                                <button type="button" className="delete" disabled={deleting !== null}
                                    onClick={() => remove(task)} aria-label={`Delete ${task.title}`}>
                                    {deleting === task.id ? 'Deleting…' : 'Delete'}
                                </button>
                            </div>
                        </li>
                    ))}
                </ul>
            )}
            {(pageNumber > 1 || hasNextPage) && (
                <nav className="row-actions" aria-label="Task pages">
                    {pageNumber > 1 && <Link href={pageNumber === 2 ? '/tasks' : `/tasks?page=${pageNumber - 1}`}>Previous</Link>}
                    <span>Page {pageNumber}</span>
                    {hasNextPage && <Link href={`/tasks?page=${pageNumber + 1}`}>Next</Link>}
                </nav>
            )}
        </main>
    );
}
