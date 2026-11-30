# RabbitMQ en el Sistema Escolar — eventos de notificaciones

## Qué se integró

RabbitMQ funciona como un **broker de mensajes independiente**. Cuando el backend Java recibe `POST /api/notifications/send` y está habilitado `RABBITMQ_ENABLED=true`, publica un evento persistente en la cola duradera `escolar.notificaciones.v1`. Un proceso Python separado (`rabbitmq_worker.py`) lo consume y confirma con **ACK** después de procesarlo.

**El trabajador actual solo registra en consola el ID/tipo del evento; no manda correos ni SMS reales.** El formulario **Notificaciones** del Sistema Escolar llama ahora al backend Java, en lugar de simular el envío solo en el navegador. La API responde HTTP **202 Encolado**, que significa que RabbitMQ confirmó que el mensaje entró a la cola, **no** que la notificación llegó al destinatario.

La publicación usa RabbitMQ **Management HTTP API (puerto 15672)** para no incorporar Maven al backend Java existente. El consumidor utiliza AMQP con `pika` (puerto 5672). La cola se crea como duradera; los mensajes se publican con `delivery_mode=2`.

## Arquitectura

```text
Interfaz Sistema Escolar
   |
   +--> Java (localhost:8081): POST /api/notifications/send
                  |
                  +--> RabbitMqPublisher.java
                          |
                          +-- HTTP API :15672 --> RabbitMQ
                                                  |
                                                  | cola escolar.notificaciones.v1
                                                  v
                                      rabbitmq_worker.py
                                      (proceso Python independiente)
                                      Procesa/ACK y registra evento
```

## Preparación en Windows

Requisitos: Docker Desktop, Java 11+, Python 3.9+.

Actualiza a `feature/rabbitmq-eventos-notificaciones`.

1. **Terminal PowerShell 1**, en la carpeta del proyecto, escoge credenciales locales privadas. Ejemplo: genera una contraseña fuerte y colócala en lugar del marcador; no la publiques en capturas.

```powershell
$env:RABBITMQ_USER = "escolar_demo"
$env:RABBITMQ_PASSWORD = "REEMPLAZAR_POR_CONTRASENA_FUERTE"
docker compose -f docker-compose.rabbitmq.yml up -d
```

> Si cambias la contraseña de un contenedor que ya tiene volumen persistente, puede mantener las credenciales anteriores; primero comprueba el acceso al panel. No elimines volúmenes si contienen mensajes importantes.

2. **En esa terminal**, habilita RabbitMQ y arranca Java. Conserva la clave OpenWeatherMap si quieres que también funcione el clima.

```powershell
$env:RABBITMQ_ENABLED = "true"
javac -encoding UTF-8 Main.java ProfactClient.java WeatherHandler.java ServiceMetrics.java RabbitMqPublisher.java EscolarHttpServer.java
java EscolarHttpServer
```

3. Abre **otra terminal** PowerShell y vuelve a definir allí `RABBITMQ_USER` y `RABBITMQ_PASSWORD` con exactamente los valores del paso 1. Instala `pika` y ejecuta el consumidor:

```powershell
python -m pip install pika
python rabbitmq_worker.py
```

Si Windows utiliza el lanzador `py`, usa `py -m pip install pika` y `py rabbitmq_worker.py`.

4. Abre el panel RabbitMQ en **http://127.0.0.1:15672/** y entra con el usuario/contraseña configurados. La cola es `escolar.notificaciones.v1`.

## Prueba de una notificación (tercera terminal)

```powershell
$payload = @{
  destinatario = "prueba@ejemplo.test"
  canal = "EMAIL"
  titulo = "Prueba RabbitMQ"
  mensaje = "Evento de prueba desde Sistema Escolar"
} | ConvertTo-Json

Invoke-RestMethod -Uri http://localhost:8081/api/notifications/send -Method Post -ContentType "application/json" -Body $payload
```

**Resultado esperado (en modo RabbitMQ):** respuesta con `status: encolado`, `broker: rabbitmq` y un `event_id`, HTTP 202. El worker imprime el ID y el tipo `notification.requested`. Si detienes el worker, los eventos se acumulan como **Ready** en la cola; al reiniciarlo, se consumen y el contador disminuye.

### Prueba de tolerancia a fallos

- Si apagas RabbitMQ y dejas `RABBITMQ_ENABLED=true`, Java responde **503** a las publicaciones que no puede confirmar, sin afirmar que entregó el mensaje.
- Si no quieres usar RabbitMQ temporalmente, detén Java, configura `$env:RABBITMQ_ENABLED = "false"` y vuelve a iniciarlo: se conserva la implementación síncrona original de `NotificationService`.
- El monitor Health Status del puerto 8090 permanece independiente. El broker puede verificarse adicionalmente desde su panel de administración.

## Aclaraciones y límites

- Los mensajes contienen destinatario y contenido de notificaciones: RabbitMQ debe quedar en red privada. El archivo Docker Compose publica ambos puertos **solo en loopback 127.0.0.1**, para desarrollo local.
- Esta demo no implementa entrega real por SMTP/SMS, reintentos con backoff/cola de errores, deduplicación, transacciones outbox, métricas avanzadas ni autenticación empresarial del lado de servidor.
- Si la respuesta de publicación falla tras haber recibido el broker un mensaje, podría existir un estado incierto. Usa `event_id` para deduplicación en una versión productiva.
- La cola persistente es una mejora de durabilidad, pero no equivale a garantías de entrega extremo a extremo.
- No incluir claves ni contraseñas reales en GitHub y no publicar el panel 15672 en Internet.
