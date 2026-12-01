# Oracle Cloud deploy (one VM)

One Always Free Ampere VM (Ubuntu, `VM.Standard.A1.Flex`, 1 OCPU / 6 GB) in `eu-amsterdam-1` runs everything with Docker Compose:

| Service | What |
|---|---|
| `caddy` | HTTPS on ports 80/443, certificate renewed automatically |
| `api` | `backend/Dockerfile`, one worker |
| `db` | PostgreSQL 17, data in the `cozy_db-data` volume |

- **Address:** `https://51-170-179-54.sslip.io`. sslip.io turns the IP into a name, so no domain is needed. That URL is `RELEASE_API_BASE_URL`.
- **Login:** `ssh -i secrets/oracle-ssh.key ubuntu@51.170.179.54`, with the key from the repo's git-ignored `secrets/` folder.
- **Code:** `~/Cozy-Doubling`, a clone of this public repo.

## Files on the server only (git-ignored)

`~/Cozy-Doubling/deploy/oracle/.env`:

```properties
DOMAIN=51-170-179-54.sslip.io
POSTGRES_PASSWORD=
ENVIRONMENT=production
SECRET_KEY=
GOOGLE_CLIENT_IDS=
REVENUECAT_SECRET_KEY=
REVENUECAT_WEBHOOK_AUTH=
```

The server values come from `secrets/release.env`; `POSTGRES_PASSWORD` is random hex. Write values without comments on the same line. Copy `secrets/firebase-service-account.json` next to it.

## Checkup from your own PC (`checkup.sh`)

Run it on your own Linux PC from a network that allows SSH (port 22). It needs `ssh`, `scp`, `curl` and `openssl`, and the key in `secrets/oracle-ssh.key`.

| Command | What it does |
|---|---|
| `deploy/oracle/checkup.sh` | Checks everything and copies the backups to `secrets/backups/`. Changes nothing on the server. |
| `deploy/oracle/checkup.sh --update` | Also installs OS updates and newer Postgres, Caddy and Python images. |
| `deploy/oracle/checkup.sh --deploy` | Also deploys the latest `main` (`git pull` + rebuild). |
| `deploy/oracle/checkup.sh --reboot` | Reboots the server first (when it says a reboot is needed) and waits for it. |
| `deploy/oracle/checkup.sh --install-timer` | Runs the plain checkup once a day with a systemd user timer (or after boot if the PC was off; while the PC has no internet it retries every 10 minutes, silently). You get a desktop notification when something is wrong. |

It checks:
- **From the internet:** the API answers, and the HTTPS certificate isn't about to expire.
- **On the server:**
  - The containers are up and haven't been crashing, and there are no server errors in the API log.
  - Disk and memory are fine.
  - OS updates, automatic security updates, and whether a reboot is pending.
  - The newest backup is fresh and readable, and the cron jobs are in place.
  - Whether the server runs the latest `main`.
- **Usage:** accounts, active people and sessions, as counts only.

It exits 0 when all is fine, 1 with warnings and 2 with problems.

Copies older than 14 days are deleted from `secrets/backups/` too. The privacy policy says backups are gone after 14 days and are encrypted, so keep the repo on an encrypted disk.

## Everyday commands (on the server, in `~/Cozy-Doubling/deploy/oracle`)

| Task | Command |
|---|---|
| Update to the latest `main` | `git -C ~/Cozy-Doubling pull && docker compose up -d --build` |
| Status | `docker compose ps` |
| API logs | `docker compose logs -f api` |
| Restart | `docker compose restart api` |
| Backup now | `./backup.sh` |

## Logs

Container logs are capped at 3 x 10 MB per service and emptied every Monday (the privacy policy promises at most 7 days). Root's crontab:

```
0 4 * * 1 truncate -s 0 /var/lib/docker/containers/*/*-json.log
```

## Backups

`backup.sh` runs every night at 03:30 from cron and keeps 14 days in `~/backups`:

```
30 3 * * * /home/ubuntu/Cozy-Doubling/deploy/oracle/backup.sh
```

These dumps live on the same VM. `checkup.sh` copies them to `secrets/backups/` on your PC.

Restore: `gunzip -c cozy-DATE.sql.gz | docker compose exec -T db psql -U cozy -d cozy` into an empty database.

## One-time server setup (already done)

1. Oracle network: ingress TCP 22, 80, 443 from `0.0.0.0/0`.
2. Ubuntu firewall: Oracle's image rejects everything except SSH, so allow 80 and 443 before the reject rule, then `sudo netfilter-persistent save`.
3. `sudo apt install docker.io docker-compose-v2 git`, then `sudo usermod -aG docker ubuntu`.
4. `git clone https://github.com/RedPho/Cozy-Doubling.git`, add `.env` and the Firebase JSON, then `docker compose up -d --build`.
