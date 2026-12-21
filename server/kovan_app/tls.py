"""The server's self-signed certificate. Phones pin its SHA-256, so no certificate authority is involved.

The key is made once with the system `openssl` (P-256) and kept 0600 in the state directory."""

from __future__ import annotations

import hashlib
import os
import shutil
import ssl
import subprocess
import time
from pathlib import Path

OPENSSL_CANDIDATES = ("/usr/bin/openssl", "/opt/homebrew/bin/openssl", "/usr/local/bin/openssl")


def openssl() -> str:
    for path in OPENSSL_CANDIDATES:
        if os.access(path, os.X_OK):
            return path
    found = shutil.which("openssl")
    if not found:
        raise RuntimeError("openssl is required to create the server certificate")
    return found


def named_curve(cert: Path) -> bool:
    """True when the key names its curve (P-256 by OID). Apple's TLS refuses explicit curve parameters, which
    LibreSSL's `openssl req` writes unless asked for a named curve (iPhone: URLSession error -1200)."""
    text = subprocess.run([openssl(), "x509", "-in", str(cert), "-noout", "-text"], capture_output=True, text=True,
                          timeout=30).stdout
    return "ASN1 OID: prime256v1" in text


def ensure_certificate(state_dir: Path) -> tuple[Path, Path]:
    """The certificate and key, made on first use. A certificate with explicit curve parameters (made by an earlier
    version) is set aside and replaced; phones paired to it must pair again, because the fingerprint changes."""
    cert, key = state_dir / "cert.pem", state_dir / "key.pem"
    if cert.exists() and key.exists():
        if named_curve(cert):
            return cert, key
        stamp = time.strftime("%Y%m%dT%H%M%S")
        for old_file in (cert, key):
            os.replace(old_file, old_file.with_name(f"{old_file.stem}.explicit-curve-{stamp}{old_file.suffix}"))
    old = os.umask(0o077)
    try:
        subprocess.run(
            [openssl(), "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1",
             "-pkeyopt", "ec_param_enc:named_curve", "-nodes",
             "-keyout", str(key), "-out", str(cert), "-days", "3650", "-subj", "/CN=kovan-app"],
            check=True, capture_output=True, timeout=60)
    finally:
        os.umask(old)
    os.chmod(key, 0o600)
    os.chmod(cert, 0o600)
    if not named_curve(cert):
        raise RuntimeError("openssl made a certificate without a named curve; phones would refuse it")
    return cert, key


def fingerprint(cert: Path) -> str:
    """SHA-256 over the DER bytes, lowercase hex: what the phone compares with the presented certificate."""
    der = ssl.PEM_cert_to_DER_cert(cert.read_text(encoding="ascii"))
    return hashlib.sha256(der).hexdigest()


def server_context(cert: Path, key: Path) -> ssl.SSLContext:
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(cert, key)
    return context
