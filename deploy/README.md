# Deploying

One cheap VPS: the fat jar under systemd, Postgres, Caddy in front for TLS, CrowdSec banning attackers, GoAccess for traffic, and a nightly `pg_dump` to object storage. GitHub Actions builds, tests and deploys every push to `main`.

**On Scaleway: follow [scaleway.md](scaleway.md).** `provision.sh` does the one-time setup below in one go on Ubuntu 26.04 (24.04 also works); the manual steps are here for other hosts.

## Moving an existing server from Postgres 16 to 18

If the data doesn't matter (a test server): stop the app, drop the old cluster, remove the old packages and run `provision.sh` again. It keeps `/etc/gorefest/env` (and so the mail, BGG and backup keys), installs Postgres 18 and recreates the database role and database from the env file's password; the app's migrations then run on the next start.

```bash
sudo systemctl stop gorefest
sudo pg_dropcluster --stop 16 main
sudo apt purge -y 'postgresql-16*' postgresql postgresql-client-16
cd deploy && sudo bash provision.sh <domain> "<deploy public key>"   # from a copy of deploy/ on the server
```

If the data matters, install `postgresql-18` from the PostgreSQL repository next to 16 and run `pg_upgradecluster 16 main` instead; take a `pg_dump` first.

## One-time server setup (Debian/Ubuntu)

1. **Packages**
   ```bash
   sudo apt install postgresql-common rclone curl gnupg fontconfig fonts-dejavu-core
   sudo /usr/share/postgresql-common/pgdg/apt.postgresql.org.sh -y   # the PostgreSQL project's apt repository
   sudo apt install postgresql-18
   ```
   Postgres 18 is what dev (`compose.yaml`) and the tests run; Ubuntu 24.04's own `postgresql` package is 16, so don't install that one there. A server that already has an older cluster needs `pg_upgradecluster` before this.
   Java 25 and Caddy also come from their own apt repositories, because Ubuntu 24.04 ships neither `openjdk-25` nor a current Caddy (26.04 has both, but the repositories keep every release alike): Temurin 25 from Adoptium (`temurin-25-jre`) and Caddy from Cloudsmith. `provision.sh` shows the exact repository and key setup.
   `fontconfig` and a font are needed for the invite preview image (Java2D).
   Also `goaccess` (Ubuntu's own package), and CrowdSec from its own repository: `curl -fsSL https://install.crowdsec.net | sudo sh`, then `sudo apt install crowdsec crowdsec-firewall-bouncer-nftables` and `sudo cscli collections install crowdsecurity/linux crowdsecurity/caddy`. Before installing, move its local API off the app's port 8080 the way `provision.sh` does (the `.local` files). Copy `deploy/crowdsec-caddy.yaml` to `/etc/crowdsec/acquis.d/caddy.yaml`, restart `crowdsec`, and install `deploy/traffic.sh` as `/usr/local/bin/gorefest-traffic`.
2. **Users and folders**: the service user `gorefest` only reads releases; a `deploy` user (member of group `gorefest`) writes them.
   ```bash
   sudo useradd --system --home /opt/gorefest --shell /usr/sbin/nologin gorefest
   sudo useradd --create-home --shell /bin/bash --groups gorefest deploy
   sudo install -d -m 2775 -o deploy -g gorefest /opt/gorefest /opt/gorefest/releases
   sudo install -d -m 750 -o root -g gorefest /etc/gorefest
   sudo install -m 755 -o root -g root deploy/backup.sh /opt/gorefest/backup.sh
   ```
   Add the public key GitHub Actions deploys with to `/home/deploy/.ssh/authorized_keys` (directory mode 700, file mode 600, owned by `deploy`).
3. **Database**
   ```bash
   sudo -u postgres createuser --pwprompt gorefest
   sudo -u postgres createdb --owner gorefest gorefest
   ```
   The app runs its Flyway migrations at startup.
4. **Config**: copy `deploy/env.example` to `/etc/gorefest/env` (root-owned, mode 0640, group `gorefest`) and fill it in. You'll need:
   - a `SECRET_KEY` (`openssl rand -base64 48`)
   - a mail provider account (Scaleway Transactional Email, Postmark or Resend, picked by `MAIL_PROVIDER`) with a verified sending domain
   - a BGG application token (register on boardgamegeek.com)
   - an rclone remote for backups (`sudo -u gorefest rclone config`)
5. **Services**
   ```bash
   sudo cp deploy/gorefest.service deploy/gorefest-backup.service deploy/gorefest-backup.timer /etc/systemd/system/
   sudo systemctl daemon-reload && sudo systemctl enable gorefest gorefest-backup.timer
   echo 'GOREFEST_DOMAIN=boardfest.be' | sudo tee -a /etc/default/caddy
   sudo cp deploy/Caddyfile /etc/caddy/Caddyfile && sudo systemctl reload caddy
   ```
6. **Deploy user sudo**: the `deploy` user from step 2 may run `sudo systemctl restart gorefest` (and nothing else) without a password:
   ```
   deploy ALL=(root) NOPASSWD: /usr/bin/systemctl restart gorefest
   ```
   Put that line in `/etc/sudoers.d/gorefest-deploy` (mode 440).
7. **GitHub secrets**: `DEPLOY_HOST`, `DEPLOY_USER`, `DEPLOY_SSH_KEY` (private key), `DEPLOY_KNOWN_HOSTS` (`ssh-keyscan your-host`). Without them the deploy job is skipped.

## How a deploy works

CI builds and tests, then copies the jar and `deploy.sh` to the server and runs:
1. The jar becomes a new folder (jar mode 644, folder 755, so the service user can read it) under `/opt/gorefest/releases/`, and `current` points at it.
2. The service restarts, and the script waits for `/health`, which also checks the database. The wait is 90 s unless `HEALTH_WAIT` (seconds) says otherwise, and the script prints how long startup took. Startup replays the whole event log, so raise `HEALTH_WAIT` if the log grows long.
3. If the new release doesn't come up healthy, `current` goes back to the previous release. The last five releases are kept.

Migrations run when the new jar starts, so a rollback only works if migrations stay backwards compatible (add columns and tables, don't drop or rename them in the same release).

## Backups and restoring

`gorefest-backup.timer` runs `backup.sh` nightly: `pg_dump --format=custom` to a temp file, checks it with `pg_restore --list`, then uploads it to the rclone remote (`BACKUP_REMOTE`), keeping 30 days of `gorefest-*.dump` files. A failed dump never gets uploaded.

To restore, work as the service user, which can read `/etc/gorefest/env`. The env file isn't safe to `source` whole (`MAIL_FROM` has `<>` in it), so load only the backup variables:
```bash
sudo -u gorefest bash
set -a; eval "$(grep -E '^(BACKUP_|RCLONE_)' /etc/gorefest/env)"; set +a
rclone lsf "$BACKUP_REMOTE"                       # list the dumps
rclone copyto "$BACKUP_REMOTE/gorefest-2026-10-03T0330Z.dump" /tmp/restore.dump
exit
sudo systemctl stop gorefest
sudo -u gorefest bash -c 'set -a; eval "$(grep -E "^BACKUP_" /etc/gorefest/env)"; pg_restore --clean --if-exists --no-owner -d "$BACKUP_DATABASE_URI" /tmp/restore.dump'
sudo systemctl start gorefest
sudo rm /tmp/restore.dump
```
The projections rebuild from the event log on start, so nothing else needs restoring. Test this once on a scratch database (point `-d` at it) and write down how long it took.

**After a restore, erase again whoever was erased since that backup**, or they come back. Every erasure is posted to the admin's Discord channel as "Account erased" with the player id (the database can't hold that list: a restore replaces it). Collect the ids from the channel since the backup's date, then:
```bash
sudo sh -c 'echo "REAPPLY_ERASURES=id1,id2" >> /etc/gorefest/env'
sudo systemctl restart gorefest        # the log says "Re-applied N of M erasures"
sudo sed -i '/^REAPPLY_ERASURES=/d' /etc/gorefest/env
```
Ids that no longer exist are skipped, and leaving the line set does no harm, only the restart is slower. Don't open the site to people before this is done. The same goes for any account deletion you handled by hand since the backup (the "Your Boardfest account is deleted" mails are the other record).

**Retention.** Backups are kept 30 days and no longer: `backup.sh` prunes before dumping and the unit ends failed if anything older than 30 days is still in the bucket (so leave bucket versioning and object lock off). Erased data therefore leaves the backups within 30 days. Accounts nobody has signed in to for `INACTIVE_ACCOUNT_MONTHS` (default 24) get a warning mail and are erased 30 days later; the admin and hosts of a game day still to come are left alone.

## Logs

The app writes to journald, which `provision.sh` limits to 14 days (`/etc/systemd/journald.conf.d/retention.conf`, `MaxRetentionSec=14d`). Request lines hold the method, status and a scrubbed path only: no query string, and invite and poll links show as `/i/{token}` and `/p/{token}` (`loggable()`). No app code logs an email address or an IP, apart from the dev mailbox, which only runs in dev. On a server provisioned before this, run `provision.sh` again or create the drop-in by hand and restart `systemd-journald`.

Caddy's access log is on and goes to journald too (14 days), because CrowdSec and GoAccess read it. It holds the IP, but every Caddy log line goes through the `scrubbed` filter in the `Caddyfile`, which strips what `loggable()` strips: the query string and the `/i/` and `/p/` tokens become `redacted`, and Referer, cookies and response headers are dropped. The filter sits on Caddy's default logger as well, because Caddy's error lines (a 502 while the app restarts) print the request too. A new secret in a path needs a case in both `loggable()` and that regexp. To check, request `/i/SECRET?x=SECRET` and run `journalctl -u caddy | grep -c SECRET`: it should print 0.

Journald is the only place these lines may live. Ubuntu's rsyslog copies the journal into `/var/log/syslog`, which logrotate keeps for weeks (and CrowdSec, reading that file too, then saw every Caddy line twice). `provision.sh` installs `rsyslog-gorefest.conf` as `/etc/rsyslog.d/10-gorefest.conf`, which drops Caddy's and the app's lines (`SyslogIdentifier=gorefest` in `gorefest.service`) before they reach any file. On an older server: copy that file and `gorefest.service` into place, `sudo systemctl daemon-reload && sudo systemctl restart rsyslog gorefest`, and delete the copies already made (`sudo sed -i '/ caddy\[\| gorefest\[\| java\[/d' /var/log/syslog`, and `sudo rm /var/log/syslog.*`). To check, `sudo grep -c 'caddy\[' /var/log/syslog` should stay 0.

**Traffic (GoAccess).** `sudo gorefest-traffic` opens GoAccess's terminal dashboard over the last 7 days (`gorefest-traffic 1d` for a day; `q` quits). For the HTML dashboard, run `deploy/traffic-report.sh` on your own machine (`1d` for a day; `GOREFEST_SSH=root@IP` if your ssh host isn't `boardfest`). It writes the report on the server, copies it home, deletes the server's copy, opens it in your browser and deletes your copy when you press Enter (or Ctrl-C). The report holds IP addresses, which the privacy notes promise stay with the admin for 14 days at most: that's why it doesn't linger.

For longer than 14 days there is the **traffic history**: every night `gorefest-traffic-history.timer` adds the Caddy lines since its last run (a journald cursor, so each line counts once) to GoAccess's own database in `/var/lib/gorefest-traffic`, with IPs masked (`--anonymize-ip`: IPv4 to its /24, `203.0.113.57` → `203.0.113.0`; IPv6 to its /64), and writes `history.html` next to it. `deploy/traffic-report.sh history` opens that. It keeps about a year: `--keep-last=365` counts days that had traffic, which on a public server is every day (bots knock daily). Unique visitors are counted per masked IP, browser and day, so people sharing a network and browser count once. The history isn't backed up; losing the server loses only that. To start over, `sudo rm -rf /var/lib/private/gorefest-traffic`. Check it ran with `systemctl status gorefest-traffic-history` (it logs "Added N requests"). Never serve it from the site. GoAccess can also run a live HTML dashboard over its own WebSocket server; that is left out on purpose (one more long-running process, and served from the site it would put visitor IPs behind a public URL). If it's ever wanted, reach it through an SSH tunnel only.

**Bans (CrowdSec).** CrowdSec reads sshd's log and Caddy's access log (`/etc/crowdsec/acquis.d/caddy.yaml`), and the nftables bouncer drops what it bans, next to ufw. Its local API is on `127.0.0.1:8090` (`/etc/crowdsec/config.yaml.local`, and the bouncer's `.yaml.local`), because its default, 8080, is the app's port. It shares the IPs that trip a scenario with CrowdSec and gets their community blocklist back. Because the query string is scrubbed before CrowdSec sees it, the scenarios that look inside query strings (SQL injection, XSS probes) don't fire; path probing, brute force and scanners do. Useful commands:
```bash
sudo cscli metrics                       # is it reading caddy and ssh lines?
sudo cscli alerts list                   # what it noticed
sudo cscli decisions list                # who is banned now
sudo cscli decisions delete --ip 1.2.3.4 # unban (a friend behind a shared IP, say)
sudo cscli hub update && sudo cscli hub upgrade   # newer scenarios
```
If you lock yourself out of SSH, use the Scaleway console to unban.

**SSH: keys only.** Most of what CrowdSec catches is SSH password guessing, which gets nowhere because Scaleway's Ubuntu image accepts keys only. On another host, check it from your machine: `ssh -o PubkeyAuthentication=no -o PreferredAuthentications=password boardfest` should answer `Permission denied (publickey)` without asking for a password.

## After a deploy

The units are hardened (`ProtectHome`, `PrivateDevices`, `RestrictAddressFamilies`, `MemoryMax=1G` and more). After the first deploy with new unit files, or after changing them, check:
- `systemctl status gorefest` is active and `journalctl -u gorefest -n 50` shows no permission errors.
- The invite preview image still renders (open an invite link's `og:image` URL): it uses Java2D and fontconfig.
- `sudo systemctl start gorefest-backup.service` succeeds and a new dump shows up in the bucket.
- If the service is killed for memory, `journalctl -u gorefest` says so; raise `MemoryMax` (and the host size) rather than `-Xmx` first.
