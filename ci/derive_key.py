#!/usr/bin/env python3
"""Derive WeLudo's release signing key from a secret passphrase.

The same passphrase always produces the same RSA key and the same self-signed
certificate, so every CI build is signed identically and Android accepts each
new build as an update of the previous one. Nothing secret is stored in the repo:
the passphrase lives only in the GitHub secret WELUDO_SIGNING_SEED.

usage: WELUDO_SIGNING_SEED=... derive_key.py OUT.p12   (prints the keystore password)
"""
import datetime
import hashlib
import os
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID

SALT = b"weludo-release-signing-v1"


class Stream:
    """Deterministic byte stream: SHA-512 in counter mode over a stretched seed."""

    def __init__(self, key: bytes):
        self.key, self.n, self.buf = key, 0, b""

    def read(self, k: int) -> bytes:
        while len(self.buf) < k:
            self.buf += hashlib.sha512(self.key + self.n.to_bytes(8, "big")).digest()
            self.n += 1
        out, self.buf = self.buf[:k], self.buf[k:]
        return out


SMALL = [3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37, 41, 43, 47, 53, 59, 61, 67, 71, 73, 79, 83, 89, 97]


def is_prime(n: int, st: Stream) -> bool:
    for p in SMALL:
        if n % p == 0:
            return n == p
    d, r = n - 1, 0
    while d % 2 == 0:
        d //= 2
        r += 1
    for _ in range(40):  # Miller-Rabin
        a = 2 + int.from_bytes(st.read(64), "big") % (n - 3)
        x = pow(a, d, n)
        if x in (1, n - 1):
            continue
        for _ in range(r - 1):
            x = pow(x, 2, n)
            if x == n - 1:
                break
        else:
            return False
    return True


def gen_prime(bits: int, st: Stream, e: int) -> int:
    while True:
        c = int.from_bytes(st.read(bits // 8), "big")
        c |= (3 << (bits - 2)) | 1  # top two bits set (full-size modulus), odd
        if (c - 1) % e == 0:
            continue
        if is_prime(c, st):
            return c


def main() -> None:
    seed = os.environ.get("WELUDO_SIGNING_SEED", "")
    if len(seed) < 12:
        sys.exit("WELUDO_SIGNING_SEED must be at least 12 characters")
    master = hashlib.scrypt(seed.encode(), salt=SALT, n=2 ** 15, r=8, p=1, maxmem=2 ** 27, dklen=64)
    st = Stream(master)
    e = 65537
    p = gen_prime(1024, st, e)
    q = gen_prime(1024, st, e)
    while q == p:
        q = gen_prime(1024, st, e)
    if p < q:
        p, q = q, p
    n = p * q
    d = pow(e, -1, (p - 1) * (q - 1))
    key = rsa.RSAPrivateNumbers(
        p, q, d, d % (p - 1), d % (q - 1), pow(q, -1, p), rsa.RSAPublicNumbers(e, n)
    ).private_key()

    # Fixed fields + PKCS#1 v1.5 signature => byte-identical certificate on every run.
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "WeLudo")])
    cert = (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(key.public_key())
        .serial_number(0x57654C75646F)
        .not_valid_before(datetime.datetime(2026, 1, 1))
        .not_valid_after(datetime.datetime(2081, 1, 1))
        .sign(key, hashes.SHA256())
    )
    password = hashlib.sha256(master + b"keystore-password").hexdigest()[:32]
    blob = pkcs12.serialize_key_and_certificates(
        b"weludo", key, cert, None, serialization.BestAvailableEncryption(password.encode())
    )
    with open(sys.argv[1], "wb") as f:
        f.write(blob)
    fp = hashlib.sha256(cert.public_bytes(serialization.Encoding.DER)).hexdigest()
    print(f"certificate sha256: {fp}", file=sys.stderr)
    print(password)


if __name__ == "__main__":
    main()
