# Versionado de servicios 1.0 / 2.0 — Sistema Escolar

## Objetivo

Se añadió una **versión mayor 2.0** de los contratos HTTP de los servicios **Académico** y **Notificaciones**, manteniendo disponibles la implementación histórica 1.0 y las rutas originales usadas por el sistema de Nóminas de un compañero. También existe una pantalla de demostración de incompatibilidad para exposición.

### Principio de compatibilidad

- Los endpoints **originales** no se sustituyen ni se modifica su esquema de respuesta: `GET /api/academic/assignments` y `POST /api/notifications/send`.
- También se exponen alias explícitos `/api/v1/academic/assignments` y `/api/v1/notifications/send`.
- Ambas rutas v1 responden con el encabezado `X-API-Version: 1.0`, `Deprecation: true` y un aviso `X-API-Warning: Estas usando la version 1.0; sigue funcionando, considera migrar a 2.0`. **Los consumidores antiguos siguen recibiendo la misma estructura JSON**, sin exigir que modifiquen su código.
- Los contratos nuevos están en `/api/v2/...`; ya **no son intercambiables** con v1 porque cambian nombres, estructuras y metadatos.
- La **versión 2.0 rechaza con HTTP 426** un cliente que envíe explícitamente `X-Client-API-Version: 1.0`; el cliente deberá apuntar a la ruta 1.0 o actualizarse.
- No se ha modificado el servicio externo `NOMINAS_URL` (`http://127.0.0.1:8000`) del compañero: sus rutas y proxy siguen disponibles.

## Servicio 1: Académico

| Aspecto | v1.0 | v2.0 |
|---|---|---|
| Ruta | `GET /api/v1/academic/assignments` | `GET /api/v2/academic/assignments` |
| Respuesta raíz | Arreglo JSON `[...]` | Objeto `{success,apiVersion,data,meta}` |
| Identificador | `curso_id` | `courseId` |
| Materia | `materia` | `subject` |
| Profesor | `profesor` (cadena) | `teacher.fullName` (objeto) |
| Cupo | `cupo_actual`, `cupo_maximo` | `capacity.enrolled`, `capacity.limit` |
| Horario | `dia,hora_inicio,hora_fin` | `day,startsAt,endsAt` |
| Filtro | `?profesor=...` | `?teacher=...` |
| Metadatos | No | `meta.generatedAt`, `meta.filterTeacher`, `data.total` |

**Ejemplo esquemático v1:**

```json
[
  {
    "curso_id": "CURSO-01",
    "materia": "Matemáticas",
    "grupo": "A",
    "profesor": "Profesora Demo",
    "cupo_actual": 20,
    "cupo_maximo": 30,
    "horario": [{"dia":"Lunes","hora_inicio":"08:00","hora_fin":"09:00"}]
  }
]
```

**Ejemplo esquemático v2:** Los valores son *ilustrativos*, no datos reales del sistema.

```json
{
  "success": true,
  "apiVersion": "2.0",
  "data": {
    "courses": [
      {
        "courseId":"CURSO-01",
        "subject":"Matemáticas",
        "group":"A",
        "teacher":{"fullName":"Profesora Demo"},
        "room":"101",
        "credits":5,
        "capacity":{"enrolled":20,"limit":30},
        "schedule":[{"day":"Lunes","startsAt":"08:00","endsAt":"09:00"}]
      }
    ],
    "total":1
  },
  "meta": {
    "generatedAt":"2026-11-30T00:00:00Z",
    "filterTeacher":""
  }
}
```

## Servicio 2: Notificaciones

| Aspecto | v1.0 | v2.0 |
|---|---|---|
| Ruta | `POST /api/v1/notifications/send` | `POST /api/v2/notifications/send` |
| Petición | `destinatario, canal, titulo, mensaje` | Mantiene los mismos campos de entrada para facilitar migración |
| Respuesta | `status, mensaje, destinatario, canal, fecha` (modo local) o `status, broker, event_id, mensaje` (RabbitMQ) | `success, apiVersion, data.delivery, meta.requestedAt` |
| Identificador de evento | `event_id` si está en RabbitMQ | `data.eventId` si está en RabbitMQ |
| Estado de entrega | `status=encolado/exito` | `data.delivery.state=QUEUED/PROCESSED_DEMO` |
| RabbitMQ | Encola si está habilitado | También encola; **ninguna versión afirma entrega real de email/SMS** |
| Manejo de errores | `error` plano | `success:false,error.code` en validación y fallos |

**Ejemplo esquemático v2 con RabbitMQ habilitado:**

```json
{
  "success":true,
  "apiVersion":"2.0",
  "data":{"eventId":"UUID-DEMO","delivery":{"state":"QUEUED","transport":"rabbitmq","delivered":false}},
  "meta":{"requestedAt":"2026-11-30T00:00:00Z"}
}
```

## Cómo mostrar compatibilidad e incompatibilidad

La página **http://localhost:8081/versiones.html** contiene seis botones sin operaciones de escritura:

1. **Antiguo compatible:** `GET /api/version/compatibility?client_version=1.0&mode=compatible` ⇒ **HTTP 200**, campo `usingLegacy:true` y mensaje: *Estas usando la version vieja 1.0...*.
2. **Antiguo estricto:** `GET /api/version/compatibility?client_version=1.0&mode=strict` ⇒ **HTTP 426**, código `VERSION_INCOMPATIBLE`.
3. **Académico 1.0:** devuelve el arreglo antiguo e incluye cabecera de aviso. Es lo que el compañero puede seguir usando.
4. **Académico 2.0:** devuelve el nuevo objeto y `apiVersion:2.0`.
5. **Acceso v1 → ruta v2:** `GET /api/v2/academic/assignments` con `X-Client-API-Version: 1.0` ⇒ **HTTP 426**.
6. **Cliente actualizado:** `GET /api/version/compatibility?client_version=2.0&mode=strict` ⇒ **HTTP 200**, `usingLegacy:false`.

La ruta de demostración permite comparar ambas políticas; no cambia globalmente el servidor ni impide que el compañero continúe usando 1.0.

### Pruebas PowerShell

```powershell
# Respuesta antigua y cabeceras de compatibilidad
Invoke-WebRequest -UseBasicParsing http://localhost:8081/api/v1/academic/assignments

# Contrato nuevo
Invoke-RestMethod http://localhost:8081/api/v2/academic/assignments

# Aviso para cliente 1.0 (compatible)
Invoke-RestMethod "http://localhost:8081/api/version/compatibility?client_version=1.0&mode=compatible"

# Error esperado HTTP 426 para cliente que quiere usar 2.0 con versión 1.0
try {
  Invoke-RestMethod -Uri http://localhost:8081/api/v2/academic/assignments -Headers @{"X-Client-API-Version"="1.0"}
} catch {
  $_.ErrorDetails.Message
}
```

## Compilar y ejecutar

```powershell
git fetch origin
git switch feature/versionado-servicios-v2
git pull origin feature/versionado-servicios-v2

# Detén Java anterior con Ctrl+C, después:
javac -encoding UTF-8 Main.java ProfactClient.java WeatherHandler.java ServiceMetrics.java RabbitMqPublisher.java ApiVersioning.java EscolarHttpServer.java
java EscolarHttpServer
```

Abre el Sistema Escolar en `http://localhost:8081/` e inicia sesión como Administración o Desarrollador. En el menú lateral aparece **Versiones API 1.0 / 2.0**, que abre la demostración en otra pestaña. También puedes acceder directamente a `http://localhost:8081/versiones.html`.

## Límites y riesgos conocidos

- Esta es una versión **de demostración académica**: los endpoints existentes carecen de autenticación empresarial sólida y el parseo JSON de Notificaciones conserva el parser simplificado del proyecto previo. No se considera listo para producción.
- Se conservan contratos v1 porque son dependencias activas del servicio del compañero. La advertencia de obsolescencia no es fecha de eliminación: no se ha anunciado ninguna.
- Para retirar v1 en producción se necesitarían medición de consumidores, acuerdo con el equipo del compañero, periodo de migración y pruebas de contrato automatizadas.
- No modificar los endpoints externos de Nóminas sin coordinar el cambio: esta rama versiona las APIs del **Sistema Escolar**.
- La compilación y las pruebas HTTP todavía deben ejecutarse en el equipo local antes de presentar el proyecto como validado.
