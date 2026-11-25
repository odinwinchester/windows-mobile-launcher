"""Authenticated local envelope for a Limiar PKCS12 signing keystore."""
import argparse
import hashlib
import os
import sys
from pathlib import Path

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

MAGIC = b"LIMIAR-PKCS12-V1\0"
SALT = 16
NONCE = 12


def key(password, salt):
    if len(password) < 20:
        raise ValueError("Password too short")
    return hashlib.scrypt(password, salt=salt, n=32768, r=8, p=1,
                          dklen=32, maxmem=64 * 1024 * 1024)


def seal(data, password):
    salt, nonce = os.urandom(SALT), os.urandom(NONCE)
    header = MAGIC + salt + nonce
    return header + AESGCM(key(password, salt)).encrypt(nonce, data, header)


def open_backup(payload, password):
    end = len(MAGIC) + SALT + NONCE
    if not payload.startswith(MAGIC) or not end + 16 <= len(payload) <= 32 * 1024:
        raise ValueError("Invalid envelope")
    salt = payload[len(MAGIC):end - NONCE]
    nonce = payload[end - NONCE:end]
    return AESGCM(key(password, salt)).decrypt(nonce, payload[end:], payload[:end])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("operation", choices=("seal", "open"))
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("password_file", type=Path)
    args = parser.parse_args()
    try:
        password = args.password_file.read_bytes()
        transform = seal if args.operation == "seal" else open_backup
        data = transform(args.source.read_bytes(), password)
        with os.fdopen(os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "wb") as stream:
            stream.write(data)
    except (InvalidTag, ValueError, OSError, RuntimeError) as exc:
        print(f"Operação de assinatura falhou ({type(exc).__name__}).", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
