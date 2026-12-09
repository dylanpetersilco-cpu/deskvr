"""Encrypted link between the PC and the headset (TLS with a pinned, self-made certificate).

Why: everything the headset receives (your screens) and sends (mouse, and keys you type, which can be
passwords) used to cross the Wi-Fi as plain HTTP. Now the companion makes its own certificate once,
keeps it next to config.json, and serves HTTPS and WSS. No certificate authority is involved, so the
headset does not "trust" it the browser way; it **pins** it instead:

- The pairing QR code carries the certificate's SHA-256 fingerprint (`fp=`), so a phone that scans it
  refuses any other certificate from the first byte (a fake PC on the Wi-Fi can't stand in).
- A phone paired by typing the 6-digit code trusts the certificate it sees on that first connection
  (trust on first use) and shows a short check code; the PC window shows the same one to compare.
- After that the phone refuses a different certificate and asks you to pair again.

The same TCP port answers both plain HTTP (only the "get the phone app" page, the APK download and
/health) and TLS: the first byte of a TLS connection is 0x16, so the server peeks at it.
"""
from __future__ import annotations

import datetime
import hashlib
import os
import ssl

CERT_FILE = "deskvr-cert.pem"
KEY_FILE = "deskvr-key.pem"

# First byte of a TLS record carrying a handshake (ClientHello).
TLS_HANDSHAKE = 0x16


def fingerprint_der(der: bytes) -> str:
    """Lower-case hex SHA-256 of the certificate (DER), the value the headset pins."""
    return hashlib.sha256(der).hexdigest()


def check_code(fp_hex: str) -> str:
    """Short code people can compare on both screens: first 48 bits as 'ABCD-EF12-3456'."""
    h = fp_hex.replace(":", "").upper()[:12]
    return "-".join(h[i:i + 4] for i in range(0, 12, 4))


def _generate(cert_path: str, key_path: str, common_name: str) -> None:
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.x509.oid import NameOID

    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, common_name[:60] or "DeskVR PC")])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder()
            .subject_name(name).issuer_name(name)
            .public_key(key.public_key())
            .serial_number(x509.random_serial_number())
            .not_valid_before(now - datetime.timedelta(days=1))
            .not_valid_after(now + datetime.timedelta(days=365 * 20))
            .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
            .sign(key, hashes.SHA256()))
    # Write the key first with owner-only permissions where the OS supports it.
    flags = os.O_WRONLY | os.O_CREAT | os.O_TRUNC
    fd = os.open(key_path, flags, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                  serialization.NoEncryption()))
    with open(cert_path, "wb") as f:
        f.write(cert.public_bytes(serialization.Encoding.PEM))


class Identity:
    """This PC's certificate: made once, reused on every start so pinned headsets keep working."""

    def __init__(self, folder: str, common_name: str = "DeskVR PC"):
        self.cert_path = os.path.join(folder, CERT_FILE)
        self.key_path = os.path.join(folder, KEY_FILE)
        if not (os.path.isfile(self.cert_path) and os.path.isfile(self.key_path)):
            _generate(self.cert_path, self.key_path, common_name)
        with open(self.cert_path, "rb") as f:
            der = ssl.PEM_cert_to_DER_cert(f.read().decode("ascii"))
        self.fingerprint = fingerprint_der(der)
        self.check_code = check_code(self.fingerprint)

    def server_context(self) -> ssl.SSLContext:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.minimum_version = ssl.TLSVersion.TLSv1_2
        ctx.load_cert_chain(self.cert_path, self.key_path)
        return ctx


def try_identity(folder: str, common_name: str = "DeskVR PC") -> tuple[Identity | None, str | None]:
    """Identity, or (None, reason) when the cryptography package is missing or the folder is read-only."""
    try:
        return Identity(folder, common_name), None
    except Exception as e:  # noqa: BLE001 - reported to the user, plain HTTP refuses screen content then
        return None, f"{type(e).__name__}: {e}"
