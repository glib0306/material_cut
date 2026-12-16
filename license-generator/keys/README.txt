SmartCut signing key
====================

smartcut_private.pem is the ECDSA P-256 PRIVATE key that signs every license.
Anyone who has it can issue licenses for any machine.

- Never commit it, email it or copy it to a shared drive. .gitignore excludes keys/*.pem.
- Keep at least one offline backup, for example an encrypted USB stick in a safe.
  If the key is lost, no new licenses can be issued for the current app builds.
- The matching public key is shipped inside the apps:
    shared/license/smartcut_public.pem  (desktop, bundled at build time)
    shared/license/smartcut_public.b64  (Android, SPKI DER in base64)

Rotating the key (only needed if it leaks or is lost):
  python -c "import license_core as lc; lc.generate_keypair('keys/smartcut_private.pem', '../shared/license/smartcut_public.pem')"
  Then regenerate smartcut_public.b64 and test-vectors.json, rebuild both apps
  and reissue every license. Licenses signed with the old key stop working in the new builds.

The key in this folder was generated during development. Before the first real
customer license, consider rotating it on a trusted offline machine.
