"""Optional localhost integration test. Run from the repository root on a disposable emulator."""

import base64
import datetime
import gc
import os
import pathlib
import subprocess
import sys
import tempfile
import threading
import time
import wave

import uvicorn
from cryptography import x509
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives import serialization as ser
from cryptography.hazmat.primitives.asymmetric import rsa


def main():
    sys.path.insert(0, os.path.abspath("homelab"))
    if len(sys.argv) != 2 or not sys.argv[1].startswith("emulator-"):
        raise SystemExit("Pass the serial of a disposable Android emulator.")
    adb = ["adb", "-s", sys.argv[1]]

    def run(*args):
        return subprocess.check_output(adb + list(args), text=True, timeout=45)

    with tempfile.TemporaryDirectory() as d:
        folder = pathlib.Path(d)
        os.environ.update(HOME=d, LISTENER_DB=d + "/demo.db", LISTENER_DATA_DIR=d + "/data")
        import app
        import db

        conn = db.init_db()
        db.create_device_key(conn, "test")
        conn.execute("UPDATE devices SET key=? WHERE device_id='test'", ("ab" * 32,))
        conn.commit()
        key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "localhost")])
        now = datetime.datetime.now(datetime.timezone.utc)
        cert = (
            x509.CertificateBuilder()
            .subject_name(name)
            .issuer_name(name)
            .public_key(key.public_key())
            .serial_number(123456)
            .not_valid_before(now - datetime.timedelta(days=1))
            .not_valid_after(now + datetime.timedelta(days=1))
            .add_extension(x509.SubjectAlternativeName([x509.DNSName("localhost")]), critical=False)
            .sign(key, hashes.SHA256())
        )
        (folder / "cert").write_bytes(cert.public_bytes(ser.Encoding.PEM))
        (folder / "priv").write_bytes(
            key.private_bytes(ser.Encoding.PEM, ser.PrivateFormat.PKCS8, ser.NoEncryption())
        )
        server = uvicorn.Server(
            uvicorn.Config(
                app.app,
                host="127.0.0.1",
                port=18346,
                lifespan="off",
                ssl_certfile=d + "/cert",
                ssl_keyfile=d + "/priv",
            )
        )
        thread = threading.Thread(target=server.run, daemon=True)
        thread.start()
        time.sleep(1)
        if not server.started:
            raise RuntimeError("Test server failed to start")
        run("reverse", "--no-rebind", "tcp:18346", "tcp:18346")
        try:
            result = run(
                "shell",
                "am",
                "instrument",
                "-w",
                "-e",
                "loopbackCert",
                base64.b64encode(cert.public_bytes(ser.Encoding.DER)).decode(),
                "org.listener.capture.test/org.listener.capture.VaultCheck",
            )
            print(result)
            assert "PASS" in result and "HTTPS ingest" in result
            row = conn.execute("SELECT * FROM chunks").fetchone()
            assert row and row["marked"] == 1 and row["device"] == "test" and row["seq"] == 1234567890123
            with wave.open(row["path"], "rb") as f:
                assert (f.getframerate(), f.getnchannels(), f.getnframes()) == (16000, 1, 1600)
            print("PASS synthetic WAV received by real FastAPI code with device, mark and sequence")
        finally:
            run("reverse", "--remove", "tcp:18346")
            server.should_exit = True
            thread.join(3)
            conn.close()
            gc.collect()


if __name__ == "__main__":
    main()
