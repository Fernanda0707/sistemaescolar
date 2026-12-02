# Versiones dentro de cada módulo (Estado de Cuenta y Cursos)

## Qué se cambió

Las versiones **no se seleccionan en una página separada**. Ahora hay botones **Versión 1.0** y **Versión 2.0** dentro de:

- **Estado de Cuenta**: v1 conserva la vista anterior con cargos, pagar (demo), timbrado condicionado por plan/rol e historial de pagos simulados. v2 muestra indicadores separados **pendiente, pagado y total de cargos**, tarjetas de datos con estructura anidada y JSON 2.0.
- **Cursos y Horarios**: v1 conserva la tabla original y el botón de crear cursos para los roles autorizados; v2 muestra tarjetas de cursos, docente como objeto, resumen de capacidad disponible, metadatos y JSON 2.0.

En ambos módulos, la versión 1.0 es la predeterminada para no alterar el flujo de otros usuarios.

## Endpoints reales en Java

| Módulo | Versión 1.0 | Versión 2.0 |
|---|---|---|
| Estado de Cuenta | `GET /api/v1/finance/account-status` | `GET /api/v2/finance/account-status` |
| Académico | `GET /api/v1/academic/assignments` | `GET /api/v2/academic/assignments` |

El nuevo endpoint v1 de Estado de Cuenta devuelve una **lista JSON plana** con `concepto_id`, `estudiante_id`, `descripcion`, `monto_neto`, `estatus`, `vencimiento`. La v2 devuelve un objeto `{success,apiVersion,data,meta}` con `data.charges` y un resumen `data.summary`; cada cargo incluye un objeto `student`, `amount` (`value` y `currency`) y `payment` (`status` y `dueDate`).

Los nuevos endpoints son de **solo lectura**: no procesan pagos ni timbran CFDI.

**Nota importante sobre datos:** el frontend v1 actual utiliza cargos y pagos de demostración en JavaScript/localStorage. La v2 consulta los cargos de demostración del servicio `FinanceService` en memoria de Java. Por eso, un pago simulado realizado en v1 no actualizará v2. Es una demostración de contratos de API distintos, no una migración de BD ni un libro mayor sincronizado.

## Compatibilidad con tu compañero

Se conservan intactas las rutas históricas `GET /api/academic/assignments` y `POST /api/notifications/send`. Los alias explícitos v1 siguen disponibles y agregan cabeceras de aviso. El sistema del compañero puede continuar en la versión antigua mientras la nueva pantalla de Cursos utiliza 2.0.

Para demostrar incompatibilidad (HTTP **426 VERSION_INCOMPATIBLE**) se conserva `http://localhost:8081/versiones.html`, sin alterar el funcionamiento de los botones internos.

## Cómo actualizar

```powershell
git fetch origin
git switch feature/versiones-integradas-panel
git pull origin feature/versiones-integradas-panel

# Detener Java anterior con Ctrl+C, luego compilar:
javac -encoding UTF-8 Main.java ProfactClient.java WeatherHandler.java ServiceMetrics.java RabbitMqPublisher.java ApiVersioning.java FinanceVersioning.java EscolarHttpServer.java
java EscolarHttpServer
```

Abre `http://localhost:8081/`, inicia sesión con Administración y entra a **Estado de Cuenta**. Prueba **Versión 1.0** y **Versión 2.0**; después entra a **Cursos y Horarios** para comparar sus dos vistas.

En PowerShell también puedes probar:

```powershell
Invoke-RestMethod http://localhost:8081/api/v1/finance/account-status
Invoke-RestMethod http://localhost:8081/api/v2/finance/account-status
Invoke-RestMethod http://localhost:8081/api/v1/academic/assignments
Invoke-RestMethod http://localhost:8081/api/v2/academic/assignments
```

Para demostrar incompatibilidad con un cliente que se identifica como versión 1.0:

```powershell
try {
  Invoke-RestMethod http://localhost:8081/api/v2/academic/assignments -Headers @{"X-Client-API-Version"="1.0"}
} catch {
  $_.ErrorDetails.Message
}
```

## Alcance de seguridad

Estos son contratos de demostración local con datos académicos ficticios. Actualmente el backend no autentica ni autoriza de forma sólida a los consumidores API, por lo que **no debe usarse con datos financieros o estudiantiles reales**. Antes de producción se requiere autorización por sesión y empresa, filtrado de datos en el servidor, sincronización de BD, pruebas de contrato y migraciones.
