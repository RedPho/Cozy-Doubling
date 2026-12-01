#!/usr/bin/env bash
# Checks the Oracle server and copies its backups to this PC. Run it from your own Linux PC
# (any folder; it finds the repo by itself):
#
#   deploy/oracle/checkup.sh                  checks + copy new backups (safe, changes nothing on the server)
#   deploy/oracle/checkup.sh --update         also install OS updates and refresh the containers
#   deploy/oracle/checkup.sh --deploy         also deploy the latest main (git pull + rebuild)
#   deploy/oracle/checkup.sh --reboot         reboot the server first, wait for it, then check
#   deploy/oracle/checkup.sh --install-timer  run the plain checkup every day (systemd user timer)
#
# Flags can be combined (--update --deploy). Exit code: 0 all fine, 1 warnings, 2 problems.
# Settings (environment variables): COZY_HOST, COZY_URL, COZY_SSH_KEY, COZY_BACKUP_DIR.
set -u
# Plain C locale: decimal points and dates parse the same on every PC (e.g. a Turkish locale).
export LC_ALL=C

SCRIPT_PATH="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/$(basename "${BASH_SOURCE[0]}")"
REPO_ROOT="$(cd "$(dirname "$SCRIPT_PATH")/../.." && pwd)"
HOST="${COZY_HOST:-ubuntu@51.170.179.54}"
URL="${COZY_URL:-https://51-170-179-54.sslip.io}"
KEY="${COZY_SSH_KEY:-$REPO_ROOT/secrets/oracle-ssh.key}"
BACKUP_DIR="${COZY_BACKUP_DIR:-$REPO_ROOT/secrets/backups}"
# The privacy policy promises backups are gone after 14 days, so copies here follow the same rule.
KEEP_DAYS=14

UPDATE=0 DEPLOY=0 REBOOT=0
for arg in "$@"; do
  case "$arg" in
    --update) UPDATE=1 ;;
    --deploy) DEPLOY=1 ;;
    --reboot) REBOOT=1 ;;
    --install-timer) INSTALL_TIMER=1 ;;
    -h|--help) sed -n '2,12p' "$SCRIPT_PATH" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown option: $arg (see --help)" >&2; exit 2 ;;
  esac
done

# --------------------------------------------------------------------------- output

if [ -t 1 ]; then
  C_OK=$'\e[32m' C_WARN=$'\e[33m' C_FAIL=$'\e[31m' C_INFO=$'\e[36m' C_DIM=$'\e[2m' C_END=$'\e[0m'
else
  C_OK='' C_WARN='' C_FAIL='' C_INFO='' C_DIM='' C_END=''
fi
WARNS=0 FAILS=0

say() {  # say OK|WARN|FAIL|INFO message
  local status="$1"; shift
  case "$status" in
    OK)   printf '%s  ok  %s %s\n' "$C_OK" "$C_END" "$*" ;;
    WARN) printf '%s WARN %s %s\n' "$C_WARN" "$C_END" "$*"; WARNS=$((WARNS + 1)) ;;
    FAIL) printf '%s FAIL %s %s\n' "$C_FAIL" "$C_END" "$*"; FAILS=$((FAILS + 1)) ;;
    *)    printf '%s info %s %s\n' "$C_INFO" "$C_END" "$*" ;;
  esac
}
section() { printf '\n%s== %s ==%s\n' "$C_DIM" "$1" "$C_END"; }

# --------------------------------------------------------------------------- timer install

if [ "${INSTALL_TIMER:-0}" = 1 ]; then
  unit_dir="$HOME/.config/systemd/user"
  mkdir -p "$unit_dir"
  cat > "$unit_dir/cozy-checkup.service" <<EOF
[Unit]
Description=Cozy Doubling server checkup and backup copy

[Service]
Type=oneshot
ExecStart="$SCRIPT_PATH"
# Exit code 75 = this PC has no internet yet: try again in 10 minutes instead of raising an alarm.
RestartForceExitStatus=75
RestartSec=10min
EOF
  cat > "$unit_dir/cozy-checkup.timer" <<EOF
[Unit]
Description=Daily Cozy Doubling server checkup

[Timer]
OnCalendar=daily
Persistent=true
RandomizedDelaySec=30min

[Install]
WantedBy=timers.target
EOF
  systemctl --user daemon-reload && systemctl --user enable --now cozy-checkup.timer
  echo "Installed. Runs once a day (or soon after you turn the PC on, once it has internet);"
  echo "a desktop notification appears if something is wrong."
  echo "Last run's output:  journalctl --user -u cozy-checkup -n 60"
  echo "Remove again:       systemctl --user disable --now cozy-checkup.timer"
  exit 0
fi

# --------------------------------------------------------------------------- the server-side part

# Runs on the server through ssh. Prints one "STATUS<TAB>message" line per check.
read -r -d '' REMOTE_SCRIPT <<'REMOTE'
set -u
UPDATE="$1" DEPLOY="$2"
say() { printf '%s\t%s\n' "$1" "$2"; }
cd ~/Cozy-Doubling/deploy/oracle 2>/dev/null || { say FAIL "~/Cozy-Doubling/deploy/oracle not found on the server"; exit 0; }

# ---- changes (only with flags)
if [ "$DEPLOY" = 1 ]; then
  if git -C ~/Cozy-Doubling pull -q --ff-only origin main 2>/tmp/cozy-deploy.log; then
    say OK "Code updated to $(git -C ~/Cozy-Doubling log -1 --format='%h %s')"
  else
    say FAIL "git pull failed on the server (see /tmp/cozy-deploy.log there); nothing deployed"
    DEPLOY=0
  fi
fi
if [ "$UPDATE" = 1 ]; then
  say INFO "Installing OS updates, this can take a few minutes..."
  if sudo env DEBIAN_FRONTEND=noninteractive apt-get -qq update >/tmp/cozy-apt.log 2>&1 &&
     sudo env DEBIAN_FRONTEND=noninteractive apt-get -qq -y -o Dpkg::Options::=--force-confold upgrade --with-new-pkgs >>/tmp/cozy-apt.log 2>&1; then
    sudo env DEBIAN_FRONTEND=noninteractive apt-get -qq -y autoremove >>/tmp/cozy-apt.log 2>&1
    say OK "OS updates installed"
  else
    say FAIL "OS update failed (see /tmp/cozy-apt.log on the server)"
  fi
  if docker compose pull -q db caddy >/dev/null 2>&1 && docker compose build -q --pull api >/dev/null 2>&1; then
    say OK "Container images refreshed (Postgres 17, Caddy 2, Python base)"
  else
    say FAIL "Refreshing container images failed (run 'docker compose build --pull' on the server to see why)"
  fi
fi
if [ "$UPDATE" = 1 ] || [ "$DEPLOY" = 1 ]; then
  if docker compose up -d --build >/tmp/cozy-up.log 2>&1; then
    docker image prune -f >/dev/null 2>&1
    sleep 15  # give the API time to start before the checks below
  else
    say FAIL "docker compose up failed (see /tmp/cozy-up.log on the server)"
  fi
fi

# ---- containers
for svc in db api caddy; do
  cid=$(docker compose ps -q "$svc" 2>/dev/null)
  if [ -z "$cid" ]; then say FAIL "$svc container is not running (start: docker compose up -d)"; continue; fi
  state=$(docker inspect -f '{{.State.Status}}' "$cid")
  health=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{end}}' "$cid")
  restarts=$(docker inspect -f '{{.RestartCount}}' "$cid")
  since=$(docker inspect -f '{{.State.StartedAt}}' "$cid" | cut -c1-16 | tr T ' ')
  if [ "$state" != running ]; then say FAIL "$svc is $state (logs: docker compose logs $svc)"
  elif [ -n "$health" ] && [ "$health" != healthy ]; then say FAIL "$svc is $health"
  elif [ "$restarts" -gt 0 ]; then say WARN "$svc crashed and restarted $restarts time(s) (logs: docker compose logs $svc)"
  else say OK "$svc running since $since UTC"; fi
done

errors=$(docker compose logs --no-color --since 168h api 2>/dev/null | grep -cE 'Traceback|" 5[0-9][0-9] ')
if [ "$errors" -gt 0 ]; then
  say WARN "$errors server error line(s) in the API log this week (see: docker compose logs api | grep -B3 -A20 Traceback)"
else
  say OK "No server errors in the API log this week"
fi

# ---- machine
disk=$(df -P / | awk 'NR==2 {gsub("%","",$5); print $5}')
disk_free=$(df -P -BG / | awk 'NR==2 {gsub("G","",$4); print $4}')
if [ "$disk" -ge 90 ]; then say FAIL "Disk ${disk}% full (${disk_free} GB free)"
elif [ "$disk" -ge 80 ]; then say WARN "Disk ${disk}% full (${disk_free} GB free; clean up: docker system prune)"
else say OK "Disk ${disk}% used (${disk_free} GB free)"; fi

mem_avail=$(free -m | awk '/^Mem:/ {print $7}')
mem_total=$(free -m | awk '/^Mem:/ {print $2}')
if [ "$mem_avail" -lt 400 ]; then say WARN "Only ${mem_avail} MB of ${mem_total} MB memory free"
else say OK "Memory: ${mem_avail} MB of ${mem_total} MB free"; fi

say INFO "Server up $(uptime -p | sed 's/^up //'), load $(cut -d' ' -f1-3 /proc/loadavg)"

upgradable=$(apt list --upgradable 2>/dev/null | grep -c '\[upgradable' || true)
security=$(apt list --upgradable 2>/dev/null | grep -c -- '-security' || true)
if [ "$security" -gt 0 ]; then say WARN "$security security update(s) waiting (run with --update)"
elif [ "$upgradable" -gt 0 ]; then say INFO "$upgradable non-security update(s) available (run with --update when convenient)"
else say OK "OS is up to date"; fi
if systemctl is-enabled --quiet unattended-upgrades 2>/dev/null; then say OK "Automatic security updates are on"
else say WARN "Automatic security updates are off (sudo apt install unattended-upgrades)"; fi
if [ -f /var/run/reboot-required ]; then say WARN "A reboot is needed to finish updates (run with --reboot)"; fi

# ---- backups and scheduled jobs
latest=$(ls -1t ~/backups/cozy-*.sql.gz 2>/dev/null | head -1)
if [ -z "$latest" ]; then
  say FAIL "No backups in ~/backups"
else
  age_h=$(( ($(date +%s) - $(stat -c %Y "$latest")) / 3600 ))
  size_kb=$(( $(stat -c %s "$latest") / 1024 ))
  count=$(ls -1 ~/backups/cozy-*.sql.gz | wc -l)
  if ! gzip -t "$latest" 2>/dev/null; then say FAIL "Newest backup $(basename "$latest") is damaged"
  elif ! zcat "$latest" | grep -q '^COPY public.users '; then say FAIL "Newest backup $(basename "$latest") has no users table"
  elif [ "$age_h" -gt 50 ]; then say FAIL "Newest backup is ${age_h}h old: the nightly backup stopped (see ~/backups/backup.log)"
  elif [ "$age_h" -gt 26 ]; then say WARN "Newest backup is ${age_h}h old (expected one every night)"
  else say OK "Backups: $count on the server, newest $(basename "$latest") (${size_kb} KB, ${age_h}h old)"; fi
fi
if tail -n 20 ~/backups/backup.log 2>/dev/null | grep -qi 'error'; then
  say WARN "Errors in ~/backups/backup.log (look at: tail ~/backups/backup.log)"
fi
if crontab -l 2>/dev/null | grep -q 'backup.sh'; then say OK "Nightly backup job is scheduled"
else say FAIL "Nightly backup job is missing from crontab (see deploy/oracle/README.md)"; fi
if sudo -n crontab -l 2>/dev/null | grep -q 'json.log'; then say OK "Weekly log cleanup job is scheduled"
else say WARN "Weekly log cleanup job is missing from root's crontab (privacy policy: logs kept 7 days)"; fi

# ---- code version
repo=~/Cozy-Doubling
branch=$(git -C "$repo" rev-parse --abbrev-ref HEAD 2>/dev/null)
git -C "$repo" fetch -q origin main 2>/dev/null
behind=$(git -C "$repo" rev-list --count HEAD..origin/main 2>/dev/null || echo 0)
dirty=$(git -C "$repo" status --porcelain --untracked-files=no 2>/dev/null | wc -l)
if [ "$branch" != main ]; then say WARN "Server code is on branch '$branch', not main"
elif [ "$behind" -gt 0 ]; then say INFO "Server runs $(git -C "$repo" log -1 --format=%h); main is $behind commit(s) ahead (run with --deploy)"
else say OK "Server runs the latest main ($(git -C "$repo" log -1 --format='%h, %cs'))"; fi
if [ "$dirty" -gt 0 ]; then say WARN "$dirty file(s) were edited by hand on the server (git -C ~/Cozy-Doubling status)"; fi

# ---- usage (counts only)
q() { docker compose exec -T db psql -U cozy -d cozy -At -F '|' -c "$1" 2>/dev/null; }
stats=$(q "select
  (select count(*) from users),
  (select count(*) from users where created_at > now() - interval '7 days'),
  (select count(*) from users where created_at > now() - interval '30 days'),
  (select count(distinct user_id) from focus_sessions where start_time > now() - interval '7 days'),
  (select count(distinct user_id) from focus_sessions where start_time > now() - interval '30 days'),
  (select count(*) from focus_sessions where start_time > now() - interval '7 days'),
  (select count(*) from profiles where is_supporter),
  pg_size_pretty(pg_database_size('cozy'))")
if [ -z "$stats" ]; then
  say FAIL "Could not query the database"
else
  IFS='|' read -r users new7 new30 active7 active30 sessions7 supporters dbsize <<<"$stats"
  say INFO "Accounts: $users total, +$new7 this week, +$new30 in 30 days; $supporters supporter(s)"
  say INFO "Focus: $active7 people did $sessions7 session(s) this week; $active30 people in 30 days"
  say INFO "Database size: $dbsize"
fi
REMOTE

# --------------------------------------------------------------------------- run

if [ ! -f "$KEY" ]; then
  echo "SSH key not found: $KEY (set COZY_SSH_KEY)" >&2
  exit 2
fi
chmod 600 "$KEY" 2>/dev/null  # ssh refuses keys others can read
SSH_OPTS=(-i "$KEY" -o BatchMode=yes -o ConnectTimeout=15 -o StrictHostKeyChecking=accept-new -o ServerAliveInterval=15)
DOMAIN="${URL#https://}"; DOMAIN="${DOMAIN%%/*}"

printf 'Cozy Doubling server checkup, %s\n' "$(date '+%Y-%m-%d %H:%M')"

# From the timer (no terminal) this PC may simply be offline, e.g. Wi-Fi not connected yet after
# boot. That is not a server problem: wait up to 3 minutes, then exit 75 so systemd tries again in
# 10 minutes, quietly, until there is internet. (Online = a route out and working DNS.)
online() { ip route get 1.1.1.1 >/dev/null 2>&1 && getent hosts github.com >/dev/null 2>&1; }
if [ ! -t 1 ] && ! online; then
  for _ in $(seq 1 18); do sleep 10; online && break; done
  if ! online; then
    echo "This PC has no internet yet; trying again in 10 minutes."
    exit 75
  fi
fi

if [ "$REBOOT" = 1 ]; then
  section "Reboot"
  ssh "${SSH_OPTS[@]}" "$HOST" 'sudo systemctl reboot' >/dev/null 2>&1
  say INFO "Rebooting; waiting for the API to come back (up to 5 minutes)..."
  sleep 30
  back=0
  for _ in $(seq 1 27); do
    if curl -fsS -m 5 "$URL/health" >/dev/null 2>&1; then back=1; break; fi
    sleep 10
  done
  if [ "$back" = 1 ]; then say OK "Server is back after the reboot"; else say FAIL "Server did not come back within 5 minutes"; fi
fi

section "From the internet"
read -r code secs < <(curl -sS -m 20 -o /dev/null -w '%{http_code} %{time_total}\n' "$URL/health" 2>/dev/null || echo "000 0")
secs="${secs%$'\r'}"  # curl.exe on Windows ends its output with CR
if [ "$code" = 200 ]; then say OK "API answers at $URL ($(printf "%.2f" "$secs")s)"
else say FAIL "API does not answer at $URL/health (HTTP $code)"; fi

cert_end=$(echo | openssl s_client -connect "$DOMAIN:443" -servername "$DOMAIN" 2>/dev/null | openssl x509 -noout -enddate 2>/dev/null | cut -d= -f2)
if [ -n "$cert_end" ]; then
  cert_days=$(( ($(date -d "$cert_end" +%s) - $(date +%s)) / 86400 ))
  if [ "$cert_days" -lt 3 ]; then say FAIL "HTTPS certificate expires in $cert_days day(s): Caddy cannot renew it (docker compose logs caddy)"
  elif [ "$cert_days" -lt 10 ]; then say WARN "HTTPS certificate expires in $cert_days days and should have renewed by now (docker compose logs caddy)"
  else say OK "HTTPS certificate valid for $cert_days more days (renews automatically)"; fi
else
  say WARN "Could not read the HTTPS certificate"
fi

section "On the server"
# bash -c "$(cat)": the whole script is read before it runs, so commands in it that read
# stdin (psql, apt) cannot swallow the rest of it.
remote_out=$(ssh "${SSH_OPTS[@]}" "$HOST" "bash -c \"\$(cat)\" checkup $UPDATE $DEPLOY" <<<"$REMOTE_SCRIPT" 2>&1)
ssh_rc=$?
if [ "$ssh_rc" = 255 ]; then
  say FAIL "Cannot reach the server over SSH (port 22 blocked on this network?): ${remote_out##*$'\n'}"
  SSH_OK=0
else
  SSH_OK=1
  while IFS=$'\t' read -r status message; do
    [ -z "$status" ] && continue
    case "$status" in
      OK|WARN|FAIL|INFO) say "$status" "$message" ;;
      *) say INFO "$status${message:+ $message}" ;;
    esac
  done <<<"$remote_out"
fi

section "Backups on this PC"
if [ "$SSH_OK" = 1 ]; then
  mkdir -p "$BACKUP_DIR" && chmod 700 "$BACKUP_DIR"
  # The dumps are a few KB each, so simply copy all of them again.
  if scp -q -p "${SSH_OPTS[@]}" "$HOST:backups/cozy-*.sql.gz" "$BACKUP_DIR/" 2>/dev/null; then
    say OK "Copied the server's backups to $BACKUP_DIR"
  else
    say FAIL "Copying backups failed"
  fi
else
  say WARN "Skipped copying backups (no SSH)"
fi

cutoff=$(date -d "-$KEEP_DAYS days" +%F)
removed=0
for f in "$BACKUP_DIR"/cozy-*.sql.gz; do
  [ -e "$f" ] || continue
  day="$(basename "$f" .sql.gz)"; day="${day#cozy-}"
  if [[ "$day" < "$cutoff" ]]; then rm -f "$f"; removed=$((removed + 1)); fi
done
[ "$removed" -gt 0 ] && say INFO "Deleted $removed copy/copies older than $KEEP_DAYS days (privacy policy)"

newest_local=$(ls -1 "$BACKUP_DIR"/cozy-*.sql.gz 2>/dev/null | sort | tail -1)
if [ -z "$newest_local" ]; then say WARN "No backup copies on this PC yet"
elif gzip -t "$newest_local" 2>/dev/null; then say OK "Newest copy here: $(basename "$newest_local") (readable)"
else say FAIL "Newest copy here, $(basename "$newest_local"), is damaged"; fi

# --------------------------------------------------------------------------- summary

echo
if [ "$FAILS" -gt 0 ]; then
  printf '%sProblems: %d, warnings: %d%s\n' "$C_FAIL" "$FAILS" "$WARNS" "$C_END"; rc=2
elif [ "$WARNS" -gt 0 ]; then
  printf '%sAll running, %d warning(s)%s\n' "$C_WARN" "$WARNS" "$C_END"; rc=1
else
  printf '%sAll good%s\n' "$C_OK" "$C_END"; rc=0
fi

# Run from the timer (no terminal): show a desktop notification when something needs a look.
if [ "$rc" -gt 0 ] && [ ! -t 1 ] && command -v notify-send >/dev/null 2>&1; then
  notify-send -a "Cozy Doubling" "Cozy Doubling server" \
    "$FAILS problem(s), $WARNS warning(s). Details: journalctl --user -u cozy-checkup -n 60" 2>/dev/null
fi
exit "$rc"
