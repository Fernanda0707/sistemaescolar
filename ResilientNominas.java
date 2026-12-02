import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Resiliencia para consultas GET a Nóminas: timeout, retry y servicio alterno. */
public final class ResilientNominas {
    private static final HttpClient HTTP = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(2)).build();
    private static final String PRIMARY = System.getenv().getOrDefault("NOMINAS_URL","http://127.0.0.1:8000");
    private static final String BACKUP = System.getenv().getOrDefault("NOMINAS_BACKUP_URL","http://127.0.0.1:8001");

    private ResilientNominas() {}

    public static void handle(HttpExchange exchange, boolean teacher) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            write(exchange,405,"{\"error\":\"Solo consultas GET\"}");return;
        }
        String key=teacher?"query":"empleado_id";
        String value=EscolarHttpServer.parseQueryParams(exchange.getRequestURI().getRawQuery())
            .getOrDefault(key,"");
        if(value.length()>120 || value.isBlank()){
            write(exchange,400,"{\"error\":\"Parametro obligatorio o demasiado largo\"}");return;
        }
        String path=teacher?"/api/external/docente":"/api/external/contrato";
        String suffix=path+"?"+key+"="+URLEncoder.encode(value,StandardCharsets.UTF_8);
        String primary=PRIMARY.replaceAll("/+$","")+suffix;
        String alternate=BACKUP.replaceAll("/+$","")+suffix;
        int attempts=0;
        for(int i=0;i<2;i++){
            attempts++;
            try {
                HttpResponse<String> response=request(primary);
                if(response.statusCode()<500 && response.statusCode()!=429){
                    exchange.getResponseHeaders().set("X-Resilience-Source","primary");
                    exchange.getResponseHeaders().set("X-Resilience-Attempts",String.valueOf(attempts));
                    write(exchange,response.statusCode(),response.body());return;
                }
            } catch(InterruptedException ex) {
                Thread.currentThread().interrupt();
                write(exchange,503,"{\"error\":\"Consulta interrumpida\"}");return;
            } catch(Exception ignored) {
                // Timeout o problema de conexión; reintentar una vez y después fallback.
            }
        }
        exchange.getResponseHeaders().set("X-Resilience-Attempts",String.valueOf(attempts));
        try {
            HttpResponse<String> alternative=request(alternate);
            if(alternative.statusCode()<500 && alternative.statusCode()!=429){
                exchange.getResponseHeaders().set("X-Resilience-Source","fallback");
                exchange.getResponseHeaders().set("X-Resilience-Warning",
                    "Servicio principal no disponible; respuesta del servicio alternativo");
                write(exchange,alternative.statusCode(),alternative.body());return;
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            write(exchange,503,"{\"error\":\"Consulta interrumpida\"}");return;
        } catch(Exception ignored) {}
        exchange.getResponseHeaders().set("X-Resilience-Source","unavailable");
        write(exchange,503,"{\"error\":\"Servicio principal y alternativo no disponibles\","
            +"\"service\":\"nominas\",\"timeoutMs\":2000,\"primaryAttempts\":2,\"fallbackAttempted\":true}");
    }

    private static HttpResponse<String> request(String url) throws IOException,InterruptedException {
        // URLs fijas definidas exclusivamente por el servidor, nunca por el navegador.
        HttpRequest req=HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(2)).GET().build();
        return HTTP.send(req,HttpResponse.BodyHandlers.ofString());
    }

    private static void write(HttpExchange e,int status,String text) throws IOException {
        byte[] b=text.getBytes(StandardCharsets.UTF_8);
        e.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");
        e.getResponseHeaders().set("Cache-Control","no-store");
        e.sendResponseHeaders(status,b.length);
        try(OutputStream out=e.getResponseBody()){out.write(b);}
    }
}
