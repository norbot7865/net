"""Loopback-only fixture. Prints its port once listening; stdin releases gated routes."""
import http.server
import ssl
import sys
import threading
import time

released = threading.Event()


class Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == '/slow-headers':
            released.wait(15)
        status = 503 if self.path == '/failure' else 200
        if self.path == '/redirect':
            self.send_response(302)
            self.send_header('Location', '/ok')
            self.end_headers()
            return
        self.send_response(status)
        self.send_header('X-Fixture', 'local')
        self.send_header('X-Fixture', 'second')
        if self.path == '/truncated':
            self.send_header('Content-Length', '100')
        self.end_headers()
        if self.path == '/stream':
            self.wfile.write(b'first')
            self.wfile.flush()
            released.wait(15)
            self.wfile.write(b'second')
        elif self.path == '/slow-body':
            self.wfile.write(b'start')
            self.wfile.flush()
            time.sleep(2)
        elif self.path == '/failure':
            self.wfile.write(b'unavailable')
        else:
            self.wfile.write(b'hello')

    def do_POST(self):
        data = self.rfile.read(int(self.headers['Content-Length']))
        self.send_response(200)
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *_):
        pass


def release():
    sys.stdin.buffer.read(1)
    released.set()


class Server(http.server.ThreadingHTTPServer):
    def handle_error(self, request, address):
        if not isinstance(sys.exc_info()[1], (BrokenPipeError, ConnectionResetError)):
            super().handle_error(request, address)


server = Server(('127.0.0.1', 0), Handler)
if len(sys.argv) > 1:
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(sys.argv[1], sys.argv[2])
    server.socket = context.wrap_socket(server.socket, server_side=True)
threading.Thread(target=release, daemon=True).start()
print(server.server_address[1], flush=True)
server.serve_forever()
