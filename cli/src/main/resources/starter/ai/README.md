# {{APP_NAME}}

This Laravel4j example runs an agent with a scripted model provider. It needs
Java 25 and runs without an API key, a database, or a frontend build.

```sh
./mvnw verify
java -jar target/{{APP_NAME}}.jar
```

In a second terminal, run `curl http://127.0.0.1:8080/api/demo`. The app
returns the sample prompt and the fake provider's reply:

```json
{"prompt":"What should I do next?","reply":"Pick one task and define its next action."}
```

Read `src/main/java/example/app/Routes.java` to see how each request scripts a
response and runs one agent turn. Set `HTTP_HOST` or `HTTP_PORT` to change the
bind address or port. See [AGENTS.md](AGENTS.md) for framework guidance.
