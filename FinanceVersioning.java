import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Dos contratos JSON reales para Estado de Cuenta; solo consultas GET, sin cobros. */
public final class FinanceVersioning {
    private FinanceVersioning() {}

    public static HttpHandler handler(FinanceService finance, boolean modern) {
        return e -> {
            e.getResponseHeaders().set("X-API-Version", modern ? "2.0" : "1.0");
            if (!modern) {
                e.getResponseHeaders().set("Deprecation","true");
                e.getResponseHeaders().set("X-API-Warning",
                    "Estas usando la version antigua 1.0; sigue funcionando, actualiza a 2.0.");
            }
            if (!"GET".equalsIgnoreCase(e.getRequestMethod())) {
                send(e,405,"{\"error\":\"Metodo no permitido\"}");
                return;
            }
            if (modern && !ApiVersioning.acceptsV2(e)) return;
            // Todos los cargos son datos DEMO alojados en memoria; no hay identidad
            // de sesión de backend, por ello estas rutas NO deben usarse en producción.
            List<Charge> charges=new ArrayList<>(finance.getChargesSnapshot());
            double pending=0,paid=0;
            int paidCount=0,pendingCount=0;
            StringBuilder items=new StringBuilder("[");
            for(Charge charge:charges) {
                if(items.length()>1) items.append(',');
                double net=charge.getMontoNeto();
                boolean isPaid="PAGADO".equals(charge.getEstatus());
                if(isPaid){paid+=net;paidCount++;}
                else {pending+=net;pendingCount++;}
                if(modern) {
                    items.append("{\"chargeId\":").append(q(charge.getConceptoId()))
                        .append(",\"student\":{\"id\":").append(q(charge.getEstudianteId())).append("}")
                        .append(",\"description\":").append(q(charge.getDescripcion()))
                        .append(",\"amount\":{\"value\":").append(net).append(",\"currency\":\"MXN\"}")
                        .append(",\"payment\":{\"status\":").append(q(isPaid?"PAID":"PENDING"))
                        .append(",\"dueDate\":").append(q(charge.getFechaVencimiento())).append("}}");
                } else {
                    items.append("{\"concepto_id\":").append(q(charge.getConceptoId()))
                        .append(",\"estudiante_id\":").append(q(charge.getEstudianteId()))
                        .append(",\"descripcion\":").append(q(charge.getDescripcion()))
                        .append(",\"monto_neto\":").append(net)
                        .append(",\"estatus\":").append(q(charge.getEstatus()))
                        .append(",\"vencimiento\":").append(q(charge.getFechaVencimiento())).append("}");
                }
            }
            items.append(']');
            if(modern){
                send(e,200,"{\"success\":true,\"apiVersion\":\"2.0\",\"data\":{\"charges\":"
                    +items+",\"summary\":{\"pending\":{\"value\":"+pending+",\"currency\":\"MXN\"},"
                    +"\"paid\":{\"value\":"+paid+",\"currency\":\"MXN\"},\"pendingCount\":"+pendingCount
                    +",\"paidCount\":"+paidCount+"}},\"meta\":{\"generatedAt\":"
                    +q(Instant.now().toString())+",\"source\":\"FinanceService Demo\"}}");
            }else{
                send(e,200,items.toString());
            }
        };
    }

    private static String q(String value){
        if(value==null)return "\"\"";
        StringBuilder s=new StringBuilder("\"");
        for(char c:value.toCharArray()){
            if(c=='"')s.append("\\\"");
            else if(c=='\\')s.append("\\\\");
            else if(c=='\n')s.append("\\n");
            else if(c=='\r')s.append("\\r");
            else if(c<32)s.append(String.format("\\u%04x",(int)c));
            else s.append(c);
        }
        return s.append('"').toString();
    }
    private static void send(HttpExchange exchange,int status,String json) throws IOException {
        byte[] bytes=json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control","no-store");
        exchange.sendResponseHeaders(status,bytes.length);
        try(OutputStream output=exchange.getResponseBody()){output.write(bytes);}
    }
}
