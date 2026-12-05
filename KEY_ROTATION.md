# Activation codes: encryption keys and rotation

Activation codes are stored encrypted in `code.code_value`. This page explains the formats, how to switch
from the legacy key to a key ring, and how to rotate a key later.

## Formats

| Stored value | Written by | Read with |
|---|---|---|
| `gcm:<keyId>:<base64>` | the application, when `CODES_KEYS` and `CODES_ACTIVE_KEY` are set | the key `<keyId>` of `CODES_KEYS` (AES-256-GCM, the key id is authenticated with the value) |
| plain base64, at least 32 bytes | the application before the key ring, or while it is not set | `AES_KEY` (AES-CBC) |
| plain base64, one block | very old versions | `AES_KEY` (AES-ECB) |

`AES_KEY` must stay set to the value used so far:
- it reads the values written before the key ring;
- the legacy frontend decrypts codes in the browser with it. Its bundle contains the key, so the key is
  public, and the codes stored with it are not really protected.

The legacy screens keep working after the switch: the server converts a value back to the legacy format
before sending it to them.

## First switch to the key ring (once)

1. Back up the database (at least the `code` table).
2. Generate a key: `openssl rand -base64 32`.
3. Set the environment and restart the backend:
   ```
   CODES_KEYS=k2026a:<the base64 key>
   CODES_ACTIVE_KEY=k2026a
   ```
   New codes are now written with this key. The backend refuses to start if the configuration is wrong
   (unknown active key, key not 32 bytes, invalid id). Ids are 1 to 16 letters, digits or dashes.
4. Re-encrypt the existing codes:
   - **Option A — while running:** as an administrator, call
     `POST /api/v1/servers/admin/code-encryption/re-encrypt`.
   - **Option B — at startup:** start once with `CODES_REENCRYPT_ON_STARTUP=true`, then remove the
     variable.

   The job works in batches of 200. It changes a row only if its value has not changed since it was read,
   so purchases can continue meanwhile. Running it again is safe.
5. Check the status: `GET /api/v1/servers/admin/code-encryption` gives `{activeKey, keys, total, current,
   pending}`, and `pending` should be 0.
6. Handle any unreadable codes. The re-encrypt answer lists the ids of values that could not be decrypted
   (`unreadableIds`), and the log lists them all. Those rows are left unchanged. They were already unreadable
   before the switch; look at them one by one.

## Later rotations

1. Generate a new key and add it to the ring. Keep the old one, and make the new one active:
   ```
   CODES_KEYS=k2026a:<old key>,k2027a:<new key>
   CODES_ACTIVE_KEY=k2027a
   ```
2. Restart the backend, then re-encrypt (step 4 above) until `pending` is 0.
3. Remove the old key from `CODES_KEYS` and restart.

Never remove a key while `pending` is above 0. The codes still under that key could no longer be read, and
customers who bought them could no longer see them.

## When the legacy frontend is retired

`AES_KEY` is still needed for the conversion to the legacy format. Once nothing calls the legacy endpoints
any more and every value is under the key ring (`pending` is 0), `AES_KEY` protects nothing, but it must
stay set: the application still checks for it at startup.
