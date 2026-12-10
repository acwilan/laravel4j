# {{APP_NAME}}

A Laravel4j JSON API. Build and run it with Java 25:

```sh
./mvnw verify
java -jar target/{{APP_NAME}}.jar
```

Request `curl http://127.0.0.1:8080/api/status` to get `{"status":"ok"}`.
Define routes in `src/main/java/example/app/Routes.java`. The app reads its
bind address and port from `HTTP_HOST` and `HTTP_PORT`.
