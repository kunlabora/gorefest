# Going live on Scaleway

Everything in one Scaleway project: an Instance (the server), Transactional Email (login mail) and Object Storage (backups). The console steps are yours; the server setup is `provision.sh`.

Replace `boardfest.be` with your (sub)domain and `IP` with the instance's address throughout.

## 1. Project

In the console, create a project (e.g. `boardfest`), or use the default one. Copy its **Project ID** (Project settings); it goes into `SCW_PROJECT_ID`.

Use region **Paris (fr-par)** for everything: Transactional Email only exists there.

## 2. SSH keys

- **Your key:** in Project settings → SSH keys, add `~/.ssh/id_ed25519.pub`. Instances get it for `root` at creation.
- **A key for GitHub Actions** to deploy with, only used for that:
  ```bash
  ssh-keygen -t ed25519 -f ~/.ssh/gorefest_deploy -N "" -C gorefest-deploy
  ```
  Handy: an `~/.ssh/config` entry (`Host boardfest`, `HostName IP`, `User root`, `IdentityFile ~/.ssh/gorefest_deploy`) lets you write `ssh boardfest` and `deploy@boardfest` instead of the IP below. `deploy/traffic-report.sh` expects that alias.

## 3. Instance

Compute → Instances → Create:
- Zone: `fr-par-1` (or 2)
- Type: **STARDUST1-S** (1 vCPU, 1 GB), what boardfest.be runs on. `provision.sh` adds a swap file so the JVM, Postgres and apt fit. **DEV1-S** (2 vCPU, 2 GB) gives more headroom.
- Image: **Ubuntu 26.04 (Resolute Raccoon)**
- Storage: the default local volume is plenty
- Flexible IPv4: yes

Once it's running, note the **public IPv4**. Security group: the default one lets everything in. Either restrict it to TCP 22, 80 and 443 or rely on the firewall `provision.sh` turns on (it does both).

## 4. DNS

At your DNS provider, add an **A record**: `boardfest.be → IP` (and AAAA if you enabled IPv6). If the domain lives with someone else (e.g. Route 53 at your company), ask them to delegate the subdomain to Scaleway (NS records to `ns0.dom.scw.cloud` and `ns1.dom.scw.cloud`), then add the record in Scaleway under Network → Domains and DNS. Check it before going on, since Caddy needs it to get a certificate:
```bash
dig +short boardfest.be
```

## 5. Provision the server

From the repository:
```bash
scp -r deploy root@IP:/root/
```
```bash
ssh root@IP "bash /root/deploy/provision.sh boardfest.be '$(cat ~/.ssh/gorefest_deploy.pub)'"
```
This installs Java 25, PostgreSQL 18 (from the PostgreSQL project's apt repository, so every Ubuntu release runs the same major version as dev and the tests), Caddy, CrowdSec, GoAccess and rclone, creates the `gorefest` (app) and `deploy` (CI) users, the database, the systemd units, the firewall and automatic security updates. It also writes `/etc/gorefest/env` with a fresh `SECRET_KEY` and database password.

## 6. Transactional Email

Transactional Email → Add a domain: `boardfest.be`. Scaleway then shows DNS records to add at your DNS provider:
- **SPF** (TXT) and **DKIM** (TXT): required, or mail won't be sent.
- **MX** and **DMARC**: recommended, so mail lands in inboxes rather than spam.

Wait until the domain shows as verified. New domains may start with a sending limit; that's plenty for logging in a friend group.

## 7. API key

IAM → Applications → Create application `gorefest-server`. Attach a policy scoped to your project with:
- `TransactionalEmailEmailApiCreate` (or `TransactionalEmailFullAccess`), to send mail
- `ObjectStorageFullAccess`, for the backups

Then Applications → `gorefest-server` → API keys → Generate. You get an **access key** and a **secret key**; the secret is shown once.

## 8. Backup bucket

Object Storage → Create bucket in fr-par, **private**. Bucket names are unique across all of Scaleway, so a plain `gorefest-backups` is probably taken: use something like `<you>-boardfest-backups` and put it in `BACKUP_REMOTE` below. Leave versioning and object lock off (the nightly job deletes dumps older than 30 days), and you don't need a bucket policy: the key's IAM policy is enough.

## 9. Fill in the config and deploy

On the server:
```bash
ssh -t root@IP nano /etc/gorefest/env
```
Set:
- `MAIL_API_KEY`: the secret key
- `SCW_PROJECT_ID`: from step 1
- `RCLONE_CONFIG_SCALEWAY_ACCESS_KEY_ID` and `…_SECRET_ACCESS_KEY`: the access and secret key
- `BACKUP_REMOTE`: `scaleway:<your bucket name>`. The `scaleway:` prefix is required; without it rclone treats the name as a local folder.
- `BGG_TOKEN`: once BGG approves your application. Until then, leave it empty: the app runs with BGG switched off.

If `nano` says `cannot initialize terminal type` (e.g. Ghostty's `xterm-ghostty`), install the terminal definition once with `infocmp -x $TERM | ssh root@IP 'tic -x -'`, or prefix the command with `TERM=xterm-256color`.

Empty `RCLONE_CONFIG_SCALEWAY_…` keys make rclone connect anonymously and the backup fails with a 403.

`MAIL_FROM` already says `hello@boardfest.be`; it must be on the domain you verified in step 6.

First deploy, by hand from your machine:
```bash
./gradlew buildFatJar
```
```bash
scp build/libs/gorefest.jar deploy/deploy.sh deploy@IP:/tmp/
```
```bash
ssh deploy@IP bash /tmp/deploy.sh /tmp/gorefest.jar
```

## 10. Check it

- `https://boardfest.be/health` says `ok` (Caddy fetches the certificate on the first request; give it a few seconds).
- Log in with your own email: the mail should arrive with the code in the subject.
- Invite yourself from a second account on your phone, via WhatsApp or Signal, to check the preview and the in-app browser login.
- Backups:
  ```bash
  ssh root@IP systemctl start gorefest-backup
  ```
  ```bash
  ssh root@IP journalctl -u gorefest-backup -n 20
  ```
  Then look in the bucket. Try a restore into a scratch database once (`deploy/README.md`).

Logs, if something's off:
```bash
ssh root@IP journalctl -u gorefest -n 100
```
Traffic and bans: `ssh -t root@IP gorefest-traffic` and `ssh root@IP cscli decisions list` (`deploy/README.md`, Logs).

## 11. Automatic deploys

Push the repository to GitHub and add these repository secrets:
- `DEPLOY_HOST`: `IP`
- `DEPLOY_USER`: `deploy`
- `DEPLOY_SSH_KEY`: the contents of `~/.ssh/gorefest_deploy` (the private key)
- `DEPLOY_KNOWN_HOSTS`: the output of `ssh-keyscan -t ed25519 IP`

From then on, every push to `main` builds, tests and deploys; a release that doesn't come up healthy is rolled back.

## 12. Keeping the server up to date

**What happens on its own.** `unattended-upgrades` (set up by `provision.sh`) installs updates from Ubuntu's own archive every morning around 06:00 UTC: the release itself and its `-security` pocket, which includes kernel, libc and sudo updates. The log is in `/var/log/unattended-upgrades/unattended-upgrades.log`.

**What doesn't.**
- **Packages from the other repositories:** Temurin (Adoptium), PostgreSQL (pgdg), Caddy, CrowdSec and Scaleway's own. Automatic updates leave them out, so they wait for you.
- **Rebooting:** there is no automatic reboot. A new kernel or libc is installed but only takes effect after a reboot, and `/var/run/reboot-required` says when one is due.

**Now and then** (say monthly, or when a Caddy, PostgreSQL or Java fix is announced):

1. See what's waiting and whether a reboot is due:
   ```bash
   ssh root@IP 'apt-get update -q && apt list --upgradable; cat /var/run/reboot-required 2>/dev/null || echo "no reboot needed"'
   ```
2. Take a backup first, because a PostgreSQL update restarts the database:
   ```bash
   ssh root@IP 'systemctl start gorefest-backup && journalctl -u gorefest-backup -n 5 --no-pager'
   ```
3. Upgrade. If apt asks about a changed config file (Caddy, CrowdSec, PostgreSQL), keep the local version, which is the one `provision.sh` wrote:
   ```bash
   ssh -t root@IP 'apt-get full-upgrade && apt-get autoremove --purge'
   ```
4. Reboot if it's due. Every service comes back on its own; the site is down for about a minute.
   ```bash
   ssh root@IP 'test -f /var/run/reboot-required && reboot || echo "no reboot needed"'
   ```
   No reboot but Java (`temurin-25-jre`) was updated? The app keeps running on the old JVM until it restarts, so restart it:
   ```bash
   ssh root@IP 'systemctl restart gorefest && java -version'
   ```
5. Check it:
   ```bash
   ssh root@IP 'systemctl is-active gorefest postgresql caddy crowdsec crowdsec-firewall-bouncer'
   ```
   ```bash
   curl -s https://boardfest.be/health
   ```
   If the app lost its database after a PostgreSQL restart, `systemctl restart gorefest`. If SSH stops letting you in (a CrowdSec ban, the firewall), use the instance's console in the Scaleway web UI.

**Ubuntu releases.** The server runs an LTS release (26.04). Moving to the next LTS (`do-release-upgrade`) is a bigger step: take a backup, check that every repository above has packages for the new release, and keep PostgreSQL on the same major version as dev and the tests. Rebuilding on a fresh instance with `provision.sh` and restoring the backup (`deploy/README.md`) is the cleaner way.
