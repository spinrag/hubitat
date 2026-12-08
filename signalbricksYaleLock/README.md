# Yale DPS Lock

Hubitat Z-Wave driver for Yale nexTouch and Yale Assure Lock 2 locks, with the door position sensor, lock settings and the Lock Codes capability.

Derived from [Yale Assure Lock 2](https://github.com/sleuth255/Yale_YRD4xx_Hubitat_driver) by Trunzoc/Sleuth, under the Apache License 2.0. The license header and a list of changes are at the top of `driver.groovy`.

## Supported locks

- Yale nexTouch (NTB610, AUR-NTM-62)
- Yale Assure Lock 2 and Assure Lock 2 Touch, ZW2 and ZW3 modules (YRD410, YRD420, YRD430, YRD450 and their -F versions)

## What it does

- Lock and unlock, battery, tamper alert, health check
- Lock Codes: set, change and delete a code, Get Codes, optional code encryption
- Door position sensor (parameter 19) as a contact sensor
- Lock settings as preferences and commands: sound, auto-relock, wrong-code limit and lockout, operating mode, one-touch locking, eco mode. A setting is written only when it differs from the value read back from the lock.

## Lock codes

- Installing the driver, switching a lock to it, Configure and Save Preferences never clear, delete or rewrite a code on the lock.
- The driver never logs a PIN.

## Install

Install with Hubitat Package Manager, or paste `driver.groovy` into Drivers code. Then on the lock's device page choose the driver as Type, Save, and click Configure.
