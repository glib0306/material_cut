# SmartCut License QR Generator

This is the vendor-side tool that issues offline licenses. The customer reads the Machine ID from **Settings → License** in the app and sends it to you. You generate a signed token here and send it back as a QR code (PNG or printout) or as text. The customer scans or pastes it, and the app checks it with no network connection.

## Setup (Python 3.7)

```
py -3.7 -m pip install -r requirements.txt
```

## Windows exe

`dist\SmartCutLicenseGenerator.exe` is a single file (about 15 MB) that needs no Python installed.

- **The private key is not inside the exe.** On start the exe looks for `keys\smartcut_private.pem` next to itself. If the key isn't there, it asks you to choose the file, for example from an encrypted USB stick.
- Issued licenses are logged to `out\issued_licenses.csv` next to the exe.
- Command line from a terminal: `SmartCutLicenseGenerator.exe --key E:\smartcut_private.pem --machine-id ... --to ... --out license.png`.

To rebuild the exe (Python 3.7, PyInstaller 5.13.2):

```
py -3.7 -m pip install -r requirements.txt pyinstaller==5.13.2
py -3.7 -m PyInstaller --onefile --windowed --name SmartCutLicenseGenerator --icon ..\desktop\build\icon.ico smartcut_license_generator.py
```

## GUI

```
py -3.7 smartcut_license_generator.py
```

1. Enter the Machine ID (`XXXX-XXXX-XXXX-XXXX`), the license type, "licensed to" and an expiry date (or tick lifetime).
2. Press **Generate**.
3. Press **Save PNG**, **Print** or **Copy token**.

Each license issued is appended to `out/issued_licenses.csv`.

## Command line

```
py -3.7 smartcut_license_generator.py --machine-id BC4F-7D29-91A6-E3F2 --type Professional --to "ACME Glass" --until 2027-12-31 --out license.png
```

`--until lifetime` makes a license that never expires. `--key` points to a different private key.

## Token format

`SC1.<payload>.<signature>`. The signature is ECDSA P-256 / SHA-256 over `SC1.<payload>`. See [shared/license/LICENSE_FORMAT.md](../shared/license/LICENSE_FORMAT.md). The test vectors in `shared/license/test-vectors.json` are checked by the Python, desktop and Android tests.

## Tests

```
py -3.7 test_license.py
```

The QR decode test is skipped unless `pyzbar` is installed.

## The private key

`keys/smartcut_private.pem` must stay secret. Read [keys/README.txt](keys/README.txt).
