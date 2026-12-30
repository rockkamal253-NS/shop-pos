# First launch

How to start ShopPOS on a new server with an empty database. The steps were rehearsed on 29 December 2026 with
PostgreSQL 16 and Java 21, except the parts marked *example*.

## 1. Build the program

On a computer with the source code and Docker running (without Docker some tests are skipped):

```bash
./mvnw clean verify
```

Copy `target/shop-pos-1.0.0.jar` to the server, here `/opt/shop-pos/shop-pos.jar`, and the `scripts` folder to
`/opt/shop-pos/scripts`. The server needs Java 21 and PostgreSQL 16.

## 2. Create the database

Once, as the PostgreSQL administrator (`postgres`). The tables are created by the app at its first start.

```sql
CREATE ROLE shoppos LOGIN PASSWORD 'your_password_here';
CREATE DATABASE shoppos OWNER shoppos;
```

## 3. Settings

Environment variables, in a file that only the administrator can read (`chmod 600`), never in Git. Here
`/etc/shoppos.env`:

```text
SPRING_PROFILES_ACTIVE=prod
PROD_DB_URL=jdbc:postgresql://localhost:5432/shoppos
PROD_DB_USER=shoppos
PROD_DB_PASSWORD=your_password_here
APP_ADMIN_PASSWORD=your_first_admin_password
APP_SECURITY_CODEKEY=your_long_random_key_here
APP_SHOPNAME=Name on the receipt
SERVER_ADDRESS=127.0.0.1
SERVER_PORT=8080
```

- `APP_ADMIN_PASSWORD` needs 12 or more characters and must not contain the username. With a missing or weak one the
  app stops again, and the last lines of the log say why. The first admin is called `admin`, or what
  `APP_ADMIN_USERNAME` says.
- `APP_SECURITY_CODEKEY` protects the login codes of admins ([security.md](security.md#login-code-for-admins)). Make it once
  with `openssl rand -base64 32` and never change it. Keep a copy in a safe place, not next to the backups.
- `APP_SHOPNAME` is printed on every receipt. Without it the receipt says "Corner Store".
- `SERVER_ADDRESS=127.0.0.1` lets only the reverse proxy on the same server reach the app. Without it the app
  answers the whole network without HTTPS.
- To keep logins and carts over a restart, see [security.md](security.md#keeping-logins-over-a-restart).

## 4. Start it

By hand: `java -jar /opt/shop-pos/shop-pos.jar` with the variables above. To start it with the server, use a systemd
service (*example*), with a system user `shoppos`:

```ini
[Unit]
Description=ShopPOS
After=network.target postgresql.service

[Service]
User=shoppos
EnvironmentFile=/etc/shoppos.env
ExecStart=/usr/bin/java -Xmx512m -jar /opt/shop-pos/shop-pos.jar
SuccessExitStatus=143
Restart=on-failure

[Install]
WantedBy=multi-user.target
```

It works when the log says `Seeded admin user 'admin'` and `GET /actuator/health` answers `"status":"UP"`.

Put the HTTPS reverse proxy in front (see the README, "Deploying to production"). Over plain HTTP nobody can sign in,
because browsers do not send the secure login cookie back.

## 5. Set up the shop

1. Sign in as the first admin. Then remove `APP_ADMIN_PASSWORD` from the settings file: it is only needed until the
   admin exists.
2. **Categories** first, then **Products**: every product needs a category. The stock you type for a new product is
   recorded as its first stock movement.
3. **Users**: one account for each cashier, and a spare admin account.
4. **Login code**: each admin turns it on, with "Turn on the login code" on the dashboard, and writes down the backup codes.
5. Make one small sale, look at the receipt, and void the sale.

## 6. Before the first real day

Set up the nightly backup and restore it once, see [backup.md](backup.md). Until then the dashboard warns "No good
backup is known". Three things are easy to forget:

- Keep the private backup key and its password in two safe places. Without them the backups cannot be opened.
- Set `APP_BACKUP_STATUSFILE` in `/etc/shoppos.env`, so the dashboard learns when the last good backup was made.
- Run the backup as its own system user, not as `shoppos`.

## Nobody can sign in

The only admin lost the phone and the backup codes, or `APP_SECURITY_CODEKEY` is lost. Somebody who can open the
database turns the login code off by hand. The password is still needed:

```sql
DELETE FROM login_backup_codes WHERE user_id = (SELECT id FROM users WHERE username = 'admin');
DELETE FROM login_codes WHERE user_id = (SELECT id FROM users WHERE username = 'admin');
```

Then sign in and turn it on again. With a second admin this is not needed: they press "Turn off login code" on the
Users page.
