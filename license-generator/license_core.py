"""SmartCut offline license tokens (see shared/license/LICENSE_FORMAT.md). Python 3.7+."""
import base64
import datetime
import json
import os
import sys
import re
import secrets

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

# Folder holding keys/ and out/: the script's folder, or the exe's folder when frozen by PyInstaller.
HERE = os.path.dirname(os.path.abspath(sys.executable if getattr(sys, "frozen", False) else __file__))
DEFAULT_PRIVATE_KEY = os.path.join(HERE, "keys", "smartcut_private.pem")
DEFAULT_PUBLIC_KEY = os.path.join(HERE, "..", "shared", "license", "smartcut_public.pem")

LICENSE_TYPES = ("Standard", "Professional", "Enterprise")
MACHINE_ID_RE = re.compile(r"^[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}$")


def b64url(data):
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


def b64url_decode(text):
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def normalize_machine_id(text):
    t = re.sub(r"[^0-9A-Fa-f]", "", text or "").upper()
    if len(t) != 16:
        raise ValueError("Machine ID must have 16 hexadecimal characters, e.g. BC4F-7D29-91A6-E3F2.")
    return "-".join(t[i:i + 4] for i in range(0, 16, 4))


def load_private_key(path=DEFAULT_PRIVATE_KEY):
    with open(path, "rb") as f:
        return serialization.load_pem_private_key(f.read(), password=None)


def load_public_key(path=DEFAULT_PUBLIC_KEY):
    with open(path, "rb") as f:
        return serialization.load_pem_public_key(f.read())


def make_token(private_key, machine_id, license_type, licensed_to, valid_until, issued=None, license_id=None):
    """valid_until: 'lifetime' or 'YYYY-MM-DD'."""
    mid = normalize_machine_id(machine_id)
    if license_type not in LICENSE_TYPES:
        raise ValueError("Unknown license type: %s" % license_type)
    if not licensed_to or not licensed_to.strip():
        raise ValueError("Licensed-to name is required.")
    if valid_until != "lifetime":
        datetime.datetime.strptime(valid_until, "%Y-%m-%d")  # raises ValueError if invalid
    issued = issued or datetime.date.today().isoformat()
    payload = {
        "v": 1,
        "lid": license_id or secrets.token_hex(6).upper(),
        "mid": mid,
        "type": license_type,
        "to": licensed_to.strip(),
        "until": valid_until,
        "iat": issued,
    }
    body = "SC1." + b64url(json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8"))
    sig = private_key.sign(body.encode("ascii"), ec.ECDSA(hashes.SHA256()))  # DER-encoded
    return body + "." + b64url(sig), payload


def verify_token(public_key, token, machine_id, today=None):
    """Returns (state, payload). States: valid, malformed, bad-signature, wrong-machine, expired."""
    today = today or datetime.date.today().isoformat()
    parts = (token or "").strip().split(".")
    if len(parts) != 3 or parts[0] != "SC1":
        return "malformed", None
    try:
        payload = json.loads(b64url_decode(parts[1]).decode("utf-8"))
        sig = b64url_decode(parts[2])
    except Exception:
        return "malformed", None
    if not isinstance(payload, dict) or payload.get("v") != 1:
        return "malformed", None
    try:
        public_key.verify(sig, (parts[0] + "." + parts[1]).encode("ascii"), ec.ECDSA(hashes.SHA256()))
    except InvalidSignature:
        return "bad-signature", payload
    if str(payload.get("mid", "")).upper() != machine_id.upper():
        return "wrong-machine", payload
    until = payload.get("until")
    if until != "lifetime" and not (isinstance(until, str) and until >= today):
        return "expired", payload
    return "valid", payload


def generate_keypair(private_path, public_path):
    """Creates a new key pair. Rotating keys requires rebuilding both apps with the new public key."""
    if os.path.exists(private_path):
        raise FileExistsError("A private key already exists at %s; refusing to overwrite it." % private_path)
    key = ec.generate_private_key(ec.SECP256R1())
    os.makedirs(os.path.dirname(private_path), exist_ok=True)
    with open(private_path, "wb") as f:
        f.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    with open(public_path, "wb") as f:
        f.write(key.public_key().public_bytes(serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo))
