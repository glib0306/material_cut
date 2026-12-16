# SmartCut offline license format (v1)

Licensing works fully offline, without a license server (NFR-01). The License Generator signs
a small token with a private key; the apps check it with the matching public key that is built into them.

## Machine ID

`XXXX-XXXX-XXXX-XXXX`: the first 8 bytes of a SHA-256 hash, written as upper-case hex in four groups.

| Client  | Hash input (UTF-8)                                        |
|---------|------------------------------------------------------------|
| Windows | `smartcut|windows|` + registry `HKLM\SOFTWARE\Microsoft\Cryptography\MachineGuid` (lower-case) |
| Android | `smartcut|android|` + `Settings.Secure.ANDROID_ID`         |

## Token

```
SC1.<payload>.<signature>
```

* `payload` = base64url (no padding) of the UTF-8 JSON object
  `{"v":1,"lid":"<license id>","mid":"<machine id>","type":"Standard|Professional|Enterprise","to":"<licensee>","until":"YYYY-MM-DD|lifetime","iat":"YYYY-MM-DD"}`
* `signature` = base64url (no padding) of an **ECDSA P-256 / SHA-256** signature in **DER** form,
  computed over the ASCII bytes of `SC1.<payload>`. That is everything before the second dot.
* The QR code contains the token text only. Use error-correction level M.

## Checks, in order

1. Format: three dot-separated parts, prefix `SC1`, payload JSON with `v == 1` → otherwise `malformed`.
2. Signature valid with the built-in public key → otherwise `bad-signature`.
3. `mid` equals this device's machine ID (case-insensitive) → otherwise `wrong-machine`.
4. `until` is `lifetime` or a date on or after today (local date) → otherwise `expired`.
5. Result `valid`, with `type`, `to`, `until`.

The public key is in `smartcut_public.pem` (SPKI PEM) and `smartcut_public.b64` (SPKI DER, base64).
`test-vectors.json` has tokens signed with the real key for engine tests (machine ID `BC4F-7D29-91A6-E3F2`, today `2026-12-16`).

## What a license unlocks (v1)

Without a valid license, the apps still allow everything except **export (XLSX/DOCX/PDF) and printing**.
This is a product decision that can be changed. It is defined in one place in each client:
desktop `src/main/license.ts → FEATURES_REQUIRING_LICENSE`, Android `LicenseManager.REQUIRES_LICENSE`.

## Key custody

The private key `license-generator/keys/smartcut_private.pem` must stay on the vendor's
license PC only. Never ship it with the apps or commit it to a shared repository.
To rotate keys: generate a new pair, replace the public key in both apps, rebuild, and re-issue licenses.
