# iAMap

## Setup Secrets

1. Copy the template:
   ```bash
   cp secrets.properties.example secrets.properties
   ```
2. Edit `secrets.properties` and fill in:
   - `OS_API_KEY` — your Ordnance Survey API key.
   - `IAMAP_STORE_FILE` — path or filename of your keystore (default: `iamap-release.keystore`).
   - `IAMAP_STORE_PASSWORD` — keystore password.
   - `IAMAP_KEY_ALIAS` — key alias (default: `iamap`).
   - `IAMAP_KEY_PASSWORD` — key password.

## Create a Keystore

```bash
keytool -genkeypair -v -keystore iamap-release.keystore -alias iamap \
  -keyalg RSA -keysize 2048 -validity 10000
```

If you created the keystore in the project root, either:
- Move it into `app/`, or
- Set `IAMAP_STORE_FILE` to the full path in `secrets.properties`.

## From Clone to APK

1. Install Android SDK and set `sdk.dir` in `local.properties`:
   ```
   sdk.dir=/home/youruser/Android/Sdk
   ```
2. Create `secrets.properties` (see above).
3. Build:
   ```bash
   gradle assembleRelease
   ```
4. APK output:
   ```
   app/build/outputs/apk/release/app-release.apk
   ```

## Install on a Device

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```
