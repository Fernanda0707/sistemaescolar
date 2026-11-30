import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Contratos v1/v2 independientes del proveedor de Nóminas. Java 11+, sin Maven. */
public final class ApiVersioning {
    private ApiVersioning() {}

    /** Anuncia obsolescencia sin modificar el JSON ni status del compañero v1. */
    public static Filter legacyWarning() {
        return new Filter() {
            @Override public String description() { return "Advertencia API 1.0"; }
            @Override public void doFilter(HttpExchange exchange, Chain chain) throws IOException {
                exchange.getResponseHeaders().set("X-API-Version","1.0");
                exchange.getResponseHeaders().set("X-API-Warning",
                        "Estas usando la version 1.0; sigue funcionando, considera migrar a 2.0");
                exchange.getResponseHeaders().set("Deprecation","true");
                chain.doFilter(exchange);
            }
        };
    }

    /** Solo la v2 bloquea clientes que explícitamente declaran 1.0. */
    public static boolean acceptsV2(HttpExchange e) throws IOException {
        String client = e.getRequestHeaders().getFirst("X-Client-API-Version");
        if (client != null && !"2.0".equals(client.trim())) {
            e.getResponseHeaders().set("X-API-Version","2.0");
            write(e, 426, "{\"success\":false,\"error\":{\"code\":\"VERSION_INCOMPATIBLE\","
                    + "\"message\":\"Este endpoint requiere API 2.0; tu cliente indica version "
                    + ". Usa /api/v1/academic/assignments para compatibilidad.\",\"clientVersion\":" + quote(client) + "},"
                    + "\"requiredVersion\":\"2.0\",\"compatibilityEndpoint\":\"/api/version/compatibility\"}");
            return false;
        }
        return true;
    }

    public static HttpHandler academicV2(AcademicService academic) {
        return exchange -> {
            exchange.getResponseHeaders().set("X-API-Version","2.0");
            if (!"GET".equals(exchange.getRequestMethod())) {
                write(exchange,405,"{\"success\":false,\"error\":{\"code\":\"METHOD_NOT_ALLOWED\"}}");
                return;
            }
            if (!acceptsV2(exchange)) return;
            Map<String,String> params=query(exchange.getRequestURI().getRawQuery());
            String teacher=params.getOrDefault("teacher","");
            Collection<Course> courses=academic.getAllCourses();
            StringBuilder rows=new StringBuilder("[");
            int count=0;
            for (Course c : courses) {
                if (!teacher.isBlank() && !c.getProfesor().toLowerCase().contains(teacher.toLowerCase()))
                    continue;
                if (count++>0)rows.append(',');
                rows.append("{\"courseId\":").append(quote(c.getCursoId()))
                    .append(",\"subject\":").append(quote(c.getMateria()))
                    .append(",\"group\":").append(quote(c.getGrupo()))
                    .append(",\"teacher\":{\"fullName\":").append(quote(c.getProfesor())).append("}")
                    .append(",\"room\":").append(quote(c.getAula()))
                    .append(",\"credits\":").append(c.getCreditos())
                    .append(",\"capacity\":{\"enrolled\":").append(c.getCupoActual())
                    .append(",\"limit\":").append(c.getCupoMaximo()).append("}")
                    .append(",\"schedule\":[");
                int i=0;
                for(Map<String,String> h:c.getHorario()){
                    if(i++>0)rows.append(',');
                    rows.append("{\"day\":").append(quote(h.get("dia")))
                        .append(",\"startsAt\":").append(quote(h.get("hora_inicio")))
                        .append(",\"endsAt\":").append(quote(h.get("hora_fin"))).append("}");
                }
                rows.append("]}");
            }
            rows.append(']');
            String result="{\"success\":true,\"apiVersion\":\"2.0\",\"data\":{\"courses\":"+rows
                    +",\"total\":"+count+"},\"meta\":{\"generatedAt\":"+quote(Instant.now().toString())
                    +",\"filterTeacher\":"+quote(teacher)+"}}";
            write(exchange,200,result);
        };
    }

    /** Contrato v2 de notificaciones: petición vieja compatible, respuesta envelope nueva. */
    public static HttpHandler notificationsV2(NotificationService notifications) {
        return exchange -> {
            exchange.getResponseHeaders().set("X-API-Version","2.0");
            if (!"POST".equals(exchange.getRequestMethod())) {
                write(exchange,405,"{\"success\":false,\"error\":{\"code\":\"METHOD_NOT_ALLOWED\"}}");
                return;
            }
            if (!acceptsV2(exchange)) return;
            byte[] body = exchange.getRequestBody().readNBytes(8193);
            if (body.length > 8192) {
                write(exchange,413,"{\"success\":false,\"error\":{\"code\":\"PAYLOAD_TOO_LARGE\"}}");
                return;
            }
            // Misma petición v1, distinto contrato de respuesta v2.
            Map<String,String> data=EscolarHttpServer.parseSimpleJson(new String(body,StandardCharsets.UTF_8));
            String recipient=data.getOrDefault("destinatario","");
            String channel=data.getOrDefault("canal","EMAIL").toUpperCase(java.util.Locale.ROOT);
            String title=data.getOrDefault("titulo","Aviso institucional");
            String message=data.getOrDefault("mensaje","");
            if(recipient.isBlank()||message.isBlank()){
                write(exchange,400,"{\"success\":false,\"error\":{\"code\":\"VALIDATION_ERROR\","
                    +"\"message\":\"Destinatario y mensaje son obligatorios\"}}");
                return;
            }
            if (RabbitMqPublisher.enabled()) {
                Map<String,String> event=new HashMap<>();
                event.put("destinatario",recipient);event.put("canal",channel);
                event.put("titulo",title);event.put("mensaje",message);
                try {
                    String id=RabbitMqPublisher.publishNotification(event);
                    write(exchange,202,"{\"success\":true,\"apiVersion\":\"2.0\","
                        +"\"data\":{\"eventId\":"+quote(id)+",\"delivery\":{\"state\":\"QUEUED\","
                        +"\"transport\":\"rabbitmq\",\"delivered\":false}},"
                        +"\"meta\":{\"requestedAt\":"+quote(Instant.now().toString())+"}}");
                } catch(InterruptedException interrupted){
                    Thread.currentThread().interrupt();
                    write(exchange,503,"{\"success\":false,\"error\":{\"code\":\"BROKER_INTERRUPTED\"}}");
                } catch(Exception failure){
                    write(exchange,503,"{\"success\":false,\"error\":{\"code\":\"BROKER_UNAVAILABLE\"}}");
                }
                return;
            }
            notifications.sendNotification(recipient,channel,title,message);
            write(exchange,200,"{\"success\":true,\"apiVersion\":\"2.0\","
                +"\"data\":{\"delivery\":{\"state\":\"PROCESSED_DEMO\","
                +"\"transport\":\"local\",\"delivered\":false}},"
                +"\"meta\":{\"requestedAt\":"+quote(Instant.now().toString())+"}}");
        };
    }

    /** Dos modos explícitos: compatibilidad aceptada o error real 426 para demostrar ruptura. */
    public static void compatibility(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            write(exchange,405,"{\"error\":\"Solo GET\"}"); return;
        }
        Map<String,String> q=query(exchange.getRequestURI().getRawQuery());
        String version=q.getOrDefault("client_version","1.0");
        String mode=q.getOrDefault("mode","compatible");
        if (!"1.0".equals(version) && !"2.0".equals(version)) {
            write(exchange,400,"{\"error\":\"Version no soportada; usa 1.0 o 2.0\"}"); return;
        }
        if (!"compatible".equals(mode) && !"strict".equals(mode)) {
            write(exchange,400,"{\"error\":\"Modo no soportado; usa compatible o strict\"}"); return;
        }
        exchange.getResponseHeaders().set("X-API-Version","2.0");
        boolean old="1.0".equals(version);
        if (old && "strict".equals(mode)) {
            write(exchange,426,"{\"success\":false,\"code\":\"VERSION_INCOMPATIBLE\","
                +"\"clientVersion\":\"1.0\",\"serverVersion\":\"2.0\","
                +"\"message\":\"Tu companero usa la version antigua 1.0; el modo estricto requiere 2.0.\","
                +"\"upgradeTo\":\"/api/v2/academic/assignments\","
                +"\"legacyEndpoint\":\"/api/v1/academic/assignments\"}");
            return;
        }
        write(exchange,200,"{\"success\":true,\"clientVersion\":"+quote(version)
                +",\"serverVersion\":\"2.0\",\"mode\":"+quote(mode)
                +",\"compatible\":true,\"usingLegacy\":"+old
                +",\"message\":"+quote(old
                    ? "Estas usando la version vieja 1.0. Se mantiene compatible, pero se recomienda actualizar a 2.0."
                    : "Cliente actualizado a API 2.0; contrato vigente.")
                +",\"supportedVersions\":[\"1.0\",\"2.0\"]}");
    }

    private static Map<String,String> query(String raw) {
        Map<String,String> result=new HashMap<>();
        if(raw==null||raw.isBlank())return result;
        for(String part:raw.split("&",20)){
            String[] pair=part.split("=",2);
            result.put(URLDecoder.decode(pair[0],StandardCharsets.UTF_8),
                pair.length==2?URLDecoder.decode(pair[1],StandardCharsets.UTF_8):"");
        }
        return result;
    }

    private static String quote(String raw) {
        if(raw==null)return "\"\"";
        StringBuilder b=new StringBuilder("\"");
        for(char c:raw.toCharArray()){
            if(c=='"')b.append("\\\"");
            else if(c=='\\')b.append("\\\\");
            else if(c=='\n')b.append("\\n");
            else if(c=='\r')b.append("\\r");
            else if(c=='\t')b.append("\\t");
            else if(c<32)b.append(String.format("\\u%04x",(int)c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    private static void write(HttpExchange exchange,int code,String json) throws IOException {
        byte[] bytes=json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control","no-store");
        exchange.sendResponseHeaders(code,bytes.length);
        try(OutputStream out=exchange.getResponseBody()){out.write(bytes);}
    }
}
