"""Consumidor RabbitMQ independiente (DEMO). No envia email/SMS real."""
import json
import os
import time
from datetime import datetime, timezone
import pika

QUEUE = "escolar.notificaciones.v1"
HOST = os.getenv("RABBITMQ_HOST", "127.0.0.1")
USER = os.getenv("RABBITMQ_USER", "")
PASSWORD = os.getenv("RABBITMQ_PASSWORD", "")
if not USER or not PASSWORD:
    raise SystemExit("Configura RABBITMQ_USER y RABBITMQ_PASSWORD")
PARAMS = pika.ConnectionParameters(
    host=HOST, port=int(os.getenv("RABBITMQ_PORT","5672")),
    credentials=pika.PlainCredentials(USER, PASSWORD),
    heartbeat=30, blocked_connection_timeout=20,
    connection_attempts=3, retry_delay=2)

def receive(channel, method, properties, body):
    try:
        event = json.loads(body.decode("utf-8"))
        if not isinstance(event, dict) or not all(event.get(k) for k in
            ("event_id","type","destinatario","mensaje")):
            raise ValueError("Evento incompleto")
        if event["type"] != "notification.requested":
            raise ValueError("Tipo desconocido")
        # Solo registrar ID y tipo; nunca imprimir destinatario ni contenido.
        print("[{}] Procesado ID={} tipo={}".format(
            datetime.now(timezone.utc).isoformat(), event["event_id"], event["type"]))
        channel.basic_ack(delivery_tag=method.delivery_tag)
    except (ValueError, UnicodeDecodeError, json.JSONDecodeError):
        print("Evento invalido descartado")
        channel.basic_reject(delivery_tag=method.delivery_tag, requeue=False)
    except Exception as exc:
        print("Error de worker:", type(exc).__name__)
        channel.basic_nack(delivery_tag=method.delivery_tag, requeue=True)

def run():
    while True:
        try:
            connection = pika.BlockingConnection(PARAMS)
            channel = connection.channel()
            channel.queue_declare(queue=QUEUE, durable=True)
            channel.basic_qos(prefetch_count=1)
            channel.basic_consume(queue=QUEUE, on_message_callback=receive)
            print("Worker RabbitMQ iniciado. Cola:", QUEUE)
            channel.start_consuming()
        except KeyboardInterrupt:
            print("Worker detenido")
            break
        except (pika.exceptions.AMQPError, OSError) as exc:
            print("Broker no disponible:", type(exc).__name__, "- reintentando")
            time.sleep(3)

if __name__ == "__main__":
    run()
