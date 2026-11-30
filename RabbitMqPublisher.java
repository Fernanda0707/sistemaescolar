import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * Productor de mensajes de notificaciones en RabbitMQ por Management HTTP API.
 * Evita dependencia Maven en el backend Java existente.
 * Activacion: RABBITMQ_ENABLED=true, RABBITMQ_USER, RABBITMQ_PASSWORD.
 */
public final class RabbitMqPublisher {
    private static final String QUEUE = "escolar.notificaciones.v1";
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).build();

    private RabbitMqPublisher() {}

    public static boolean enabled() {
        return "true".equalsIgnoreCase(System.getenv().getOrDefault("RABBITMQ_ENABLED", "false"));
    }

    private static String baseUrl() {
        String url = System.getenv().getOrDefault("RABBITMQ_MANAGEMENT_URL", "http://127.0.0.1:15672");
        if (!url.matches("^https?://[^/]+/?$")) throw new IllegalArgumentException("URL de RabbitMQ invalida");
        return url.replaceAll("/$", "");
    }

    private static HttpRequest.Builder request(String url) {
        String user = System.getenv().getOrDefault("RABBITMQ_USER", "");
        String pass = System.getenv().getOrDefault("RABBITMQ_PASSWORD", "");
        if (user.isBlank() || pass.isBlank())
            throw new IllegalStateException("Configura RABBITMQ_USER y RABBITMQ_PASSWORD");
        String auth = Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8));
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(4))
                .header("Authorization", "Basic " + auth)
                .header("Content-Type", "application/json");
    }

    private static String escape(String v) {
        if (v == null) return "";
        StringBuilder b = new StringBuilder();
        for (char c : v.toCharArray()) {
            switch(c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 32) b.append(String.format("\\u%04x", (int)c));
                    else b.append(c);
            }
        }
        return b.toString();
    }

    private static String send(HttpRequest req, int expectedStatus) throws IOException, InterruptedException {
        HttpResponse<String> response = CLIENT.send(req, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != expectedStatus && !(expectedStatus == 201 && response.statusCode() == 204))
            throw new IOException("RabbitMQ Management HTTP " + response.statusCode());
        return response.body();
    }

    public static String publishNotification(Map<String,String> fields) throws IOException, InterruptedException {
        if (!enabled()) throw new IllegalStateException("RabbitMQ no habilitado");
        String base = baseUrl();
        // Asegurar cola duradera, incluso despues de reiniciar RabbitMQ.
        HttpRequest create = request(base + "/api/queues/%2F/" + QUEUE)
                .PUT(HttpRequest.BodyPublishers.ofString("{\"durable\":true,\"auto_delete\":false,\"arguments\":{}}"))
                .build();
        send(create, 201);

        String id = java.util.UUID.randomUUID().toString();
        String event = "{\"event_id\":\"" + id + "\",\"type\":\"notification.requested\","
                + "\"timestamp\":\"" + java.time.Instant.now() + "\","
                + "\"destinatario\":\"" + escape(fields.get("destinatario")) + "\","
                + "\"canal\":\"" + escape(fields.get("canal")) + "\","
                + "\"titulo\":\"" + escape(fields.get("titulo")) + "\","
                + "\"mensaje\":\"" + escape(fields.get("mensaje")) + "\"}";
        // Publicar al exchange default; routing_key == nombre exacto de la cola.
        String payload = "{\"properties\":{\"delivery_mode\":2,\"content_type\":\"application/json\","
                + "\"message_id\":\"" + id + "\"},\"routing_key\":\"" + QUEUE
                + "\",\"payload\":" + quote(event) + ",\"payload_encoding\":\"string\"}";
        HttpRequest publish = request(base + "/api/exchanges/%2F/amq.default/publish")
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
        String confirmation = send(publish, 200);
        if (!confirmation.contains("\"routed\":true"))
            throw new IOException("RabbitMQ no confirmo el enrutamiento a la cola");
        return id;
    }

    private static String quote(String text) { return "\"" + escape(text) + "\""; }
}
