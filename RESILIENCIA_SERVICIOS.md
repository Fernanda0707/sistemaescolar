# Manejo de fallos en microservicios: Timeout, Retry y Fallback

## Implementación en el Sistema Escolar

Se implementaron tres mecanismos de resiliencia para **tres operaciones GET**, sin alterar las compras, pagos, notificaciones RabbitMQ ni el timbrado fiscal.

| Servicio consultado | Timeout | Retry | Alternativa |
|---|---|---|---|
| Expediente docente de Nóminas | 2 segundos por solicitud | 1 reintento (2 intentos totales) | Servicio independiente DEMO en :8001 |
| Contrato docente de Nóminas | 2 segundos por solicitud | 1 reintento (2 intentos totales) | Servicio independiente DEMO en :8001 |
| Clima actual de OpenWeatherMap | 2 segundos por solicitud | 1 reintento (2 intentos totales) | Error 503 explícito, sin datos ficticios |

**Nota:** Las imágenes PNG (tiles) del mapa meteorológico tienen un solo intento para evitar multiplicar peticiones de mosaicos. Si la clave de OpenWeatherMap está equivocada, no se reintenta el HTTP 401 porque no es un problema transitorio.

## Conceptos

- **Timeout:** corta una consulta demasiado lenta, para que el sistema no espere indefinidamente.
- **Retry:** vuelve a intentar una consulta GET si ocurre un timeout, error de red, HTTP 5xx o 429. Un HTTP 404 o 400 válido no debe reintentarse, pues es una respuesta final.
- **Fallback:** cambia la consulta al servicio alternativo cuando fallan los dos intentos del principal. El respaldo en esta actividad se llama `nominas_fallback.py`; ejecuta como proceso separado en :8001 y solo devuelve datos **DEMO marcados como no verificables**.
- **Failback** (distinto de fallback) sería regresar a usar el principal cuando vuelva a funcionar. **Este comportamiento ocurre de forma natural en nuevas consultas**: Java siempre prueba primero el :8000, de modo que cuando se recupere, deja de recurrir al :8001.

## Flujo

```text
Usuario -> Sistema Escolar Java :8081
             |
             +-> Nóminas principal :8000 (GET, 2s)
                      |
                      +-- UP/HTTP 2xx o 4xx: devolver respuesta
                      |
                      +-- Timeout, error de red, HTTP 5xx/429
                                |
                                +-> Reintentar principal (2s)
                                          |
                                          +-- Responde: devolver resultado
                                          |
                                          +-- Falla -> Fallback Nóminas DEMO :8001 (2s)
                                                           |
                                                           +-- Responde: aviso de respaldo y datos DEMO
                                                           +-- Falla: HTTP 503
```

Todos los intentos al principal usan los mismos parámetros y método GET: no se duplican cobros ni operaciones de escritura.

## Cómo ejecutar sin Docker (Windows)

**Importante:** esta rama parte de tus implementaciones anteriores (RabbitMQ, Health Status y Versionado de APIs), que se mantienen. Compila ahora incluyendo `ResilientNominas.java`.

### Terminal 1: servidor escolar

```powershell
git fetch origin
git switch feature/resiliencia-timeout-retry-fallback
git pull origin feature/resiliencia-timeout-retry-fallback

# Si el servicio de tu compañero usa otra IP, colócala aquí antes de iniciar Java.
$env:NOMINAS_URL = "http://127.0.0.1:8000"
$env:NOMINAS_BACKUP_URL = "http://127.0.0.1:8001"

# Mantén tus variables OpenWeatherMap y RabbitMQ si las necesitas.
javac -encoding UTF-8 Main.java ProfactClient.java WeatherHandler.java ServiceMetrics.java RabbitMqPublisher.java ApiVersioning.java FinanceVersioning.java ResilientNominas.java EscolarHttpServer.java
java EscolarHttpServer
```

### Terminal 2: respaldo independiente

```powershell
python nominas_fallback.py
```

Muestra `Servicio alternativo de Nóminas DEMO: http://127.0.0.1:8001`.

### Terminal 3: Nóminas principal

Si tienes disponible el sistema del compañero, ejecútalo como siempre, típicamente `python web.py`, en el puerto 8000.

## Prueba 1: servicio principal UP

1. Inicia Java :8081, Nóminas original :8000 y el alternativo DEMO :8001.
2. Abre **Sistema Escolar -> Servicios Nóminas (API)**.
3. Consulta expediente docente o contrato: debería responder el servicio principal.
4. Inspecciona la cabecera HTTP `X-Resilience-Source: primary`.

## Prueba 2: fallo y retry + fallback

1. Detén **solo** el servicio de tu compañero :8000.
2. Deja en ejecución Java :8081 y respaldo DEMO :8001.
3. Vuelve a consultar expediente o contrato.
4. El backend espera hasta 2 segundos por intento, reintenta una vez y consulta al respaldo.
5. En la pantalla verás la advertencia **FALLBACK DEMO**; el backend indica:
   - `X-Resilience-Attempts: 2`
   - `X-Resilience-Source: fallback`
6. Estos resultados **no deben utilizarse como información salarial, fiscal o laboral válida**.

Prueba directa en PowerShell:

```powershell
$response = Invoke-WebRequest -UseBasicParsing "http://localhost:8081/api/nominas/docente?query=prueba"
$response.StatusCode
$response.Headers["X-Resilience-Source"]
$response.Headers["X-Resilience-Attempts"]
$response.Content
```

Prueba también el contrato cambiando la URL por:

```text
http://localhost:8081/api/nominas/contrato?empleado_id=1
```

## Prueba 3: se cae también el respaldo

Detén :8000 **y** :8001. Una consulta nueva debe devolver HTTP **503** con `fallbackAttempted:true`. El sistema escolar y otros módulos seguirán disponibles.

## Prueba 4: recuperación o failback

Vuelve a iniciar el servicio del compañero :8000 y realiza una consulta nueva. Esta vez la cabecera debe mostrar `X-Resilience-Source: primary`; así se demuestra que el sistema regresó automáticamente a su proveedor principal.

## Prueba 5: clima

En la misma terminal donde inicias Java, configura `OPENWEATHER_API_KEY` con tu clave privada. Si OpenWeatherMap responde, el mapa funciona normalmente. En caso de timeout/fallo transitorio, el servidor realiza 2 intentos como máximo antes de HTTP 503. La clave nunca debe publicarse en GitHub.

## Alcance y limitaciones

- **El respaldo no reproduce la base de datos real de Nóminas:** es un servicio alternativo de demostración académica. Devuelve objetos compatibles con los campos que espera el frontend, marcados claramente como ficticios. No se deben hacer pagos ni decisiones laborales con estas respuestas.
- El HTTP 200 del respaldo indica que **el respaldo funcionó**, no que el servicio principal está saludable.
- El tiempo máximo aproximado para dos intentos primarios + uno alternativo es de **6 segundos de espera de red**, más tiempo de procesamiento. Cada llamada individual tiene timeout de 2 segundos.
- Las respuestas del servicio primario y alternativo no deben mezclarse ni almacenar datos DEMO como expedientes reales.
- Las validaciones/autorización empresarial y autenticación del backend actuales son demostrativas; no son protección apta para producción.
- El código de Nóminas anterior sigue presente para referencia pero las rutas activas `/api/nominas/docente` y `/api/nominas/contrato` ya pasan por `ResilientNominas`.
