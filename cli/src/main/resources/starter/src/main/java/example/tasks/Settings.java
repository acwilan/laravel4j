package example.tasks;

record Settings(String host, int port, String jdbcUrl, String dbUser, String dbPassword) {
    static Settings fromEnvironment() {
        return new Settings(
                env("HTTP_HOST", "127.0.0.1"),
                Integer.parseInt(env("HTTP_PORT", "8080")),
                env("DB_URL", "jdbc:postgresql://127.0.0.1:5432/laravel4j"),
                env("DB_USER", "laravel4j"),
                env("DB_PASSWORD", "laravel4j"));
    }

    private static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }
}
