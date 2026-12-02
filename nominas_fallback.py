"""Servicio alternativo de Nóminas para probar fallback (DEMO, sin datos personales reales).
Ejecuta: python nominas_fallback.py
"""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit, parse_qs


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        path = urlsplit(self.path)
        qs = parse_qs(path.query)
        if path.path == "/api/external/docente":
            query = qs.get("query", [""])[0][:120]
            payload = {
                "encontrado": True, "id": "DEMO-001",
                "nombre_completo": "Docente de respaldo (DEMO)",
                "activo": False, "rfc": "NO-DISPONIBLE", "curp": "",
                "puesto": "Datos de ejemplo, no verificados", "correo": "",
                "salario": None, "source": "fallback_demo",
                "warning": "No es el expediente real. No utilizar para nomina o pagos.",
                "requestedQuery": query
            }
        elif path.path == "/api/external/contrato":
            payload = {
                "encontrado": True, "id": "DEMO",
                "empleado_id": qs.get("empleado_id", [""])[0][:120],
                "tipo_contrato": "NO VERIFICADO (DEMO)",
                "tipo_jornada": "No disponible",
                "fecha_inicio": "No disponible",
                "fecha_fin": "",
                "salario_mensual": None,
                "condiciones": "Servicio de respaldo: no sustituye la base de datos real.",
                "source": "fallback_demo"
            }
        elif path.path == "/health":
            payload = {"status": "UP", "service": "nominas-fallback-demo"}
        else:
            self.send_error(404)
            return
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, fmt, *args):
        pass


if __name__ == "__main__":
    print("Servicio alternativo de Nóminas DEMO: http://127.0.0.1:8001")
    ThreadingHTTPServer(("127.0.0.1", 8001), Handler).serve_forever()
