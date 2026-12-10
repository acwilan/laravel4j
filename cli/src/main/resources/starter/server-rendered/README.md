# {{APP_NAME}}

A Laravel4j server-rendered application using FreeMarker. Build and run it with Java 25:

```sh
./mvnw verify
java -jar target/{{APP_NAME}}.jar
```

Open <http://127.0.0.1:8080/>. Define routes in
`src/main/java/example/app/Routes.java` and put HTML templates in
`src/main/resources/views/`. The app reads its bind address and port from
`HTTP_HOST` and `HTTP_PORT`.
