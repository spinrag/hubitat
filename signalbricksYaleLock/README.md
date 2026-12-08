# SignalBricks Yale Lock

Hubitat Z-Wave driver for Yale nexTouch, Yale Assure Lock 2 and first-generation Yale Assure locks, with the door position sensor, lock settings and the Lock Codes capability. Until 0.3.0 it was called **Yale DPS Lock**.

Derived from [Yale Assure Lock 2](https://github.com/sleuth255/Yale_YRD4xx_Hubitat_driver) by Trunzoc/Sleuth, under the Apache License 2.0. The license header and a list of changes are at the top of `driver.groovy`.

## Supported locks

| Lock | Z-Wave id (mfr-prod-device) | Settings |
|---|---|---|
| Yale nexTouch (NTB610, AUR-NTM-62) | 0129-8001-0B00, 0129-8008-0A00 | all, door position sensor |
| Yale Assure Lock 2 and Assure Lock 2 Touch, ZW2 and ZW3 modules (YRD410, YRD420, YRD430, YRD450 and their -F versions) | 0129-8104-... | all, door position sensor |
| Yale Assure Lever keypad, Z-Wave Plus (YRL216-ZW2) | 0129-800B-0F00 | sound (high or silent), auto-relock and time (10 to 127 s), wrong-code limit (3 to 10) and lockout (10 to 127 s), operating mode, one-touch locking |
| Yale Assure SL, older Z-Wave module | 0129-0004-0800 | sound (high or silent), auto-relock and time (10 to 127 s), wrong-code limit (3 to 10), operating mode; lockout time is read only |

On the first-generation Assure locks the driver never reads or writes the door position sensor, eco mode, or any other setting the lock doesn't list; `dpsEnabled` shows `false` and `ecoMode` shows `unsupported`.

Any other Yale lock, including a first-generation one with an id not listed here, gets the generic parameter behaviour; no setting is written to it before it has been read back from the lock.

## What it does

- Lock and unlock, battery, tamper alert, health check
- Lock Codes: set, change and delete a code, Get Codes, optional code encryption. Codes are 4 to 8 digits; `codeLength` is set to 8 when it is missing or invalid (for example after a switch from another driver), and a valid value is kept.
- Door position sensor (parameter 19) as a contact sensor, on locks that have it
- Lock settings as preferences and commands. A setting is written only when it differs from the value read back from the lock.

## Lock codes

- Installing the driver, switching a lock to it, Configure and Save Preferences never clear, delete or rewrite a code on the lock.
- The driver never logs a PIN.

## Install

Install **SignalBricks Yale Lock** with Hubitat Package Manager, or paste `driver.groovy` into Drivers code. Then on the lock's device page choose **SignalBricks Yale Lock** as Type, click **Save Device**, then **Configure**.

### Hubs on the old Yale DPS Lock driver

The driver was renamed in 0.3.0, so it installs as a new driver next to the hand-installed **Yale DPS Lock**:

1. Install the package with HPM.
2. For each lock: **Devices** → the lock → **Type** → **SignalBricks Yale Lock**, **Save Device**, then **Configure**. The codes on the lock and in `lockCodes` stay.
3. When no device uses it any more, remove **Yale DPS Lock** from Drivers code.

## Tests

The harness in `tests/` loads the driver in a stubbed Hubitat sandbox (fake lock, fake codes) and checks fingerprints, parameter gating per model and that nothing writes a code on install, Configure, Save or Refresh. Run it from the repository root with Docker:

```bash
docker run --rm --network none -v "$PWD/signalbricksYaleLock:/w:ro" groovy:4.0-jdk17 \
  groovy /w/tests/ModelsHarness.groovy /w/driver.groovy
```
