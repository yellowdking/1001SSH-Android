package com.gravityssh.app.ssh

internal object SshHardeningDaemonScripts {

    internal val APPLY_HARDENING_SCRIPT = """
exec </dev/null
umask 077
PATH="/usr/local/sbin:/usr/sbin:/sbin:${'$'}{PATH:-/usr/bin:/bin}"
export PATH
TOKEN="${'$'}1"; NEW_PORT="${'$'}2"; TARGET_USER="${'$'}3"
case "${'$'}TOKEN" in ''|*[!0-9a-fA-F]*) exit 44 ;; esac
case "${'$'}NEW_PORT" in ''|*[!0-9]*) exit 44 ;; esac

SSHD_CFG="/etc/ssh/sshd_config"
[ -f "${'$'}SSHD_CFG" ] || { echo "ERR_NO_SSHD_CFG" >&2; exit 41; }
SSHD_BIN="$(command -v sshd 2>/dev/null || true)"
if [ -z "${'$'}SSHD_BIN" ]; then
  for p in /usr/sbin/sshd /sbin/sshd /usr/local/sbin/sshd; do
    [ -x "${'$'}p" ] && { SSHD_BIN="${'$'}p"; break; }
  done
fi
[ -n "${'$'}SSHD_BIN" ] || { echo "ERR_NO_SSHD_BIN" >&2; exit 41; }

if [ "${'$'}NEW_PORT" -gt 0 ] && command -v ss >/dev/null 2>&1; then
  occ="$(ss -H -tlnp "sport = :${'$'}NEW_PORT" 2>/dev/null || true)"
  if [ -n "${'$'}occ" ]; then
    case "${'$'}occ" in *sshd*|*systemd*) ;; *) echo "ERR_PORT_IN_USE" >&2; exit 43 ;; esac
  fi
fi

BAK="/etc/ssh/.gravityssh-bak.${'$'}{TOKEN}"
rm -rf -- "${'$'}BAK" 2>/dev/null || true
mkdir -p -- "${'$'}BAK/conf.d" && cp -pf -- "${'$'}SSHD_CFG" "${'$'}BAK/sshd_config" || exit 44

HAD_GSSH_DROPIN=0
if [ -f /etc/ssh/sshd_config.d/00-gravityssh.conf ]; then
  cp -pf -- /etc/ssh/sshd_config.d/00-gravityssh.conf "${'$'}BAK/00-gravityssh.conf" || exit 44
  HAD_GSSH_DROPIN=1
fi

SOCK_UNIT=""; HAD_SOCK_DROPIN=0; HAS_SYSTEMD=0
if [ -d /run/systemd/system ] && command -v systemctl >/dev/null 2>&1; then
  HAS_SYSTEMD=1
  for u in ssh.socket sshd.socket; do
    if systemctl is-active --quiet "${'$'}u" 2>/dev/null || systemctl is-enabled --quiet "${'$'}u" 2>/dev/null; then
      SOCK_UNIT="${'$'}u"; break
    fi
  done
  if [ -n "${'$'}SOCK_UNIT" ] && [ -f "/etc/systemd/system/${'$'}{SOCK_UNIT}.d/zz-gravityssh-port.conf" ]; then
    cp -pf -- "/etc/systemd/system/${'$'}{SOCK_UNIT}.d/zz-gravityssh-port.conf" "${'$'}BAK/zz-gravityssh-port.conf" || exit 44
    HAD_SOCK_DROPIN=1
  fi
fi

ADDED_UFW=0; ADDED_FWD=0

reload_sshd_daemon() {
  if [ -n "${'$'}SOCK_UNIT" ]; then
    svc="${'$'}{SOCK_UNIT%.socket}.service"
    systemctl daemon-reload >/dev/null 2>&1 || return 1
    if [ "${'$'}NEW_PORT" -gt 0 ]; then
      systemctl stop "${'$'}svc" >/dev/null 2>&1 || true
      systemctl restart "${'$'}SOCK_UNIT" >/dev/null 2>&1 || return 1
    else
      systemctl reload "${'$'}svc" >/dev/null 2>&1 || {
        systemctl stop "${'$'}svc" >/dev/null 2>&1 || true
        systemctl restart "${'$'}SOCK_UNIT" >/dev/null 2>&1 || return 1
      }
    fi
    return 0
  fi
  if [ "${'$'}HAS_SYSTEMD" = "1" ]; then
    svc=""
    for cand in sshd.service ssh.service; do
      if systemctl is-active --quiet "${'$'}cand" 2>/dev/null || systemctl status "${'$'}cand" >/dev/null 2>&1; then
        svc="${'$'}cand"; break
      fi
    done
    if [ -n "${'$'}svc" ]; then
      km="$(systemctl show -p KillMode --value "${'$'}svc" 2>/dev/null || true)"
      if [ "${'$'}km" = "control-group" ] || [ "${'$'}km" = "mixed" ]; then
        systemctl reload "${'$'}svc" >/dev/null 2>&1 || systemctl restart "${'$'}svc" >/dev/null 2>&1 || return 1
      else
        systemctl restart "${'$'}svc" >/dev/null 2>&1 || systemctl reload "${'$'}svc" >/dev/null 2>&1 || return 1
      fi
      return 0
    fi
  fi
  command -v rc-service >/dev/null 2>&1 && { rc-service sshd restart >/dev/null 2>&1 || rc-service sshd reload >/dev/null 2>&1; } && return 0
  command -v service >/dev/null 2>&1 && { service sshd restart >/dev/null 2>&1 || service ssh restart >/dev/null 2>&1 || service sshd reload >/dev/null 2>&1 || service ssh reload >/dev/null 2>&1; } && return 0
  for initd in /etc/init.d/sshd /etc/init.d/ssh; do
    [ -x "${'$'}initd" ] && { "${'$'}initd" restart >/dev/null 2>&1 || "${'$'}initd" reload >/dev/null 2>&1; } && return 0
  done
  for pf in /run/sshd.pid /var/run/sshd.pid; do
    [ -f "${'$'}pf" ] && kill -HUP "$(cat "${'$'}pf")" >/dev/null 2>&1 && return 0
  done
  return 1
}

rollback_now() {
  need_svc="${'$'}1"
  [ -f "${'$'}BAK/sshd_config" ] && cp -pf -- "${'$'}BAK/sshd_config" "${'$'}SSHD_CFG.gssh.rb" && mv -f -- "${'$'}SSHD_CFG.gssh.rb" "${'$'}SSHD_CFG"
  for bf in "${'$'}BAK/conf.d"/*.conf; do
    [ -f "${'$'}bf" ] || continue
    bn="$(basename "${'$'}bf")"
    cp -pf -- "${'$'}bf" "/etc/ssh/sshd_config.d/${'$'}{bn}.gssh.rb" && mv -f -- "/etc/ssh/sshd_config.d/${'$'}{bn}.gssh.rb" "/etc/ssh/sshd_config.d/${'$'}{bn}"
  done
  if [ "${'$'}HAD_GSSH_DROPIN" = "1" ] && [ -f "${'$'}BAK/00-gravityssh.conf" ]; then
    cp -pf -- "${'$'}BAK/00-gravityssh.conf" /etc/ssh/sshd_config.d/00-gravityssh.conf.gssh.rb && mv -f -- /etc/ssh/sshd_config.d/00-gravityssh.conf.gssh.rb /etc/ssh/sshd_config.d/00-gravityssh.conf
  else
    rm -f -- /etc/ssh/sshd_config.d/00-gravityssh.conf
  fi
  command -v restorecon >/dev/null 2>&1 && restorecon -RF /etc/ssh >/dev/null 2>&1 || true
  if [ -n "${'$'}SOCK_UNIT" ]; then
    if [ "${'$'}HAD_SOCK_DROPIN" = "1" ] && [ -f "${'$'}BAK/zz-gravityssh-port.conf" ]; then
      mkdir -p -- "/etc/systemd/system/${'$'}{SOCK_UNIT}.d" && cp -pf -- "${'$'}BAK/zz-gravityssh-port.conf" "/etc/systemd/system/${'$'}{SOCK_UNIT}.d/zz-gravityssh-port.conf"
    else
      rm -f -- "/etc/systemd/system/${'$'}{SOCK_UNIT}.d/zz-gravityssh-port.conf"
    fi
  fi
  [ "${'$'}ADDED_UFW" = "1" ] && [ "${'$'}NEW_PORT" -gt 0 ] && command -v ufw >/dev/null 2>&1 && ufw delete allow "${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1 || true
  if [ "${'$'}ADDED_FWD" = "1" ] && [ "${'$'}NEW_PORT" -gt 0 ] && command -v firewall-cmd >/dev/null 2>&1; then
    firewall-cmd --remove-port="${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1 || true
    firewall-cmd --permanent --remove-port="${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1 || true
  fi
  [ "${'$'}need_svc" = "1" ] && { NEW_PORT=1 reload_sshd_daemon || true; }
  rm -rf -- "${'$'}BAK" 2>/dev/null || true
}

rewrite_cfg_file() {
  src="${'$'}1"; add_hdr="${'$'}2"
  cp -pf -- "${'$'}src" "${'$'}src.gssh.tmp" || return 1
  awk -v add_hdr="${'$'}add_hdr" -v has_cra="${'$'}HAS_CRA" -v is_root="${'$'}IS_ROOT_TARGET" -v new_port="${'$'}NEW_PORT" '
  BEGIN {
    if (add_hdr == "1") {
      print "# BEGIN GravitySSH Hardening"
      print "PubkeyAuthentication yes"
      print "PasswordAuthentication no"
      print "KbdInteractiveAuthentication no"
      if (has_cra == "1") print "ChallengeResponseAuthentication no"
      if (is_root == "1") print "PermitRootLogin prohibit-password"
      if (new_port + 0 > 0) print "Port " new_port
      print "# END GravitySSH Hardening"
    }
    in_blk = 0; in_match = 0
  }
  /^[[:space:]]*#[[:space:]]*BEGIN GravitySSH Hardening[[:space:]]*$/ { in_blk = 1; next }
  /^[[:space:]]*#[[:space:]]*END GravitySSH Hardening[[:space:]]*$/ { in_blk = 0; next }
  in_blk { next }
  {
    line = $0; sub(/^[[:space:]]+/, "", line)
    if (line == "" || substr(line, 1, 1) == "#") { print $0; next }
    split(line, tok, /[[:space:]=]+/); kw = tolower(tok[1])
    if (kw == "match") { in_match = 1; print $0; next }
    if (kw == "pubkeyauthentication" || kw == "passwordauthentication" ||
        kw == "kbdinteractiveauthentication" || kw == "challengeresponseauthentication" ||
        (is_root == "1" && kw == "permitrootlogin") ||
        (new_port + 0 > 0 && !in_match && kw == "port")) {
      print "# [gssh-prev] " $0; next
    }
    print $0
  }
  ' "${'$'}src" > "${'$'}src.gssh.tmp" && mv -f -- "${'$'}src.gssh.tmp" "${'$'}src"
}

[ -d /run ] && mkdir -p /run/sshd && chmod 0755 /run/sshd 2>/dev/null || true
HAS_CRA=0
"${'$'}SSHD_BIN" -t -f "${'$'}SSHD_CFG" -o ChallengeResponseAuthentication=no >/dev/null 2>&1 && HAS_CRA=1 || true
IS_ROOT_TARGET=0
[ "${'$'}TARGET_USER" = "root" ] && IS_ROOT_TARGET=1

rewrite_cfg_file "${'$'}SSHD_CFG" "1" || { rollback_now 0; exit 44; }

if [ -d /etc/ssh/sshd_config.d ] && grep -qiE '^[[:space:]]*Include[[:space:]].*sshd_config\.d' "${'$'}SSHD_CFG" 2>/dev/null; then
  for cf in /etc/ssh/sshd_config.d/*.conf; do
    [ -f "${'$'}cf" ] || continue
    bn="$(basename "${'$'}cf")"
    [ "${'$'}bn" = "00-gravityssh.conf" ] && continue
    if grep -qiE '^[[:space:]]*(PubkeyAuthentication|PasswordAuthentication|KbdInteractiveAuthentication|ChallengeResponseAuthentication|PermitRootLogin|Port)[[:space:]=]' "${'$'}cf" 2>/dev/null; then
      cp -pf -- "${'$'}cf" "${'$'}BAK/conf.d/${'$'}{bn}" && rewrite_cfg_file "${'$'}cf" "0" || { rollback_now 0; exit 44; }
    fi
  done
  {
    echo "# GravitySSH Hardening"
    echo "PubkeyAuthentication yes"
    echo "PasswordAuthentication no"
    echo "KbdInteractiveAuthentication no"
    [ "${'$'}HAS_CRA" = "1" ] && echo "ChallengeResponseAuthentication no"
    [ "${'$'}IS_ROOT_TARGET" = "1" ] && echo "PermitRootLogin prohibit-password"
    true
  } > /etc/ssh/sshd_config.d/00-gravityssh.conf.gssh.tmp && \
    chmod 0644 /etc/ssh/sshd_config.d/00-gravityssh.conf.gssh.tmp && \
    mv -f -- /etc/ssh/sshd_config.d/00-gravityssh.conf.gssh.tmp /etc/ssh/sshd_config.d/00-gravityssh.conf || { rollback_now 0; exit 44; }
fi
command -v restorecon >/dev/null 2>&1 && restorecon -RF /etc/ssh >/dev/null 2>&1 || true

"${'$'}SSHD_BIN" -t -f "${'$'}SSHD_CFG" >/dev/null 2>&1 || { rollback_now 0; exit 45; }
eff="$("${'$'}SSHD_BIN" -T -f "${'$'}SSHD_CFG" -C "user=${'$'}{TARGET_USER},host=localhost,addr=127.0.0.1" 2>/dev/null || true)"
if [ -n "${'$'}eff" ]; then
  if ! printf '%s\n' "${'$'}eff" | grep -qi '^passwordauthentication no$' || \
     ! printf '%s\n' "${'$'}eff" | grep -qi '^pubkeyauthentication yes$'; then
    rollback_now 0; exit 46
  fi
fi

if [ "${'$'}NEW_PORT" -gt 0 ]; then
  if command -v ufw >/dev/null 2>&1 && LC_ALL=C ufw status 2>/dev/null | grep -q '^Status: active'; then
    LC_ALL=C ufw status 2>/dev/null | grep -qE "^${'$'}{NEW_PORT}(/tcp)?[[:space:]]+ALLOW" || { ufw allow "${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1 && ADDED_UFW=1 || true; }
  fi
  if command -v firewall-cmd >/dev/null 2>&1 && firewall-cmd --state >/dev/null 2>&1; then
    if ! firewall-cmd --query-port="${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1; then
      firewall-cmd --add-port="${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1 && { firewall-cmd --permanent --add-port="${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1 || true; ADDED_FWD=1; } || true
    fi
  fi
  if command -v getenforce >/dev/null 2>&1 && [ "$(getenforce 2>/dev/null || true)" = "Enforcing" ] && command -v semanage >/dev/null 2>&1; then
    semanage port -a -t ssh_port_t -p tcp "${'$'}NEW_PORT" >/dev/null 2>&1 || semanage port -m -t ssh_port_t -p tcp "${'$'}NEW_PORT" >/dev/null 2>&1 || true
  fi
fi

cat > "${'$'}BAK/meta" <<EOF
HAD_GSSH_DROPIN=${'$'}{HAD_GSSH_DROPIN}
SOCK_UNIT=${'$'}{SOCK_UNIT}
HAD_SOCK_DROPIN=${'$'}{HAD_SOCK_DROPIN}
ADDED_UFW=${'$'}{ADDED_UFW}
ADDED_FWD=${'$'}{ADDED_FWD}
NEW_PORT=${'$'}{NEW_PORT}
EOF

if [ -n "${'$'}SOCK_UNIT" ] && [ "${'$'}NEW_PORT" -gt 0 ]; then
  mkdir -p -- "/etc/systemd/system/${'$'}{SOCK_UNIT}.d" || { rollback_now 0; exit 47; }
  printf '[Socket]\nListenStream=\nListenStream=%s\n' "${'$'}NEW_PORT" > "/etc/systemd/system/${'$'}{SOCK_UNIT}.d/zz-gravityssh-port.conf" || { rollback_now 0; exit 47; }
  chmod 0644 "/etc/systemd/system/${'$'}{SOCK_UNIT}.d/zz-gravityssh-port.conf" 2>/dev/null || true
fi

reload_sshd_daemon || { rollback_now 1; exit 47; }
    """.trimIndent()

    internal val ROLLBACK_HARDENING_SCRIPT = """
exec </dev/null
umask 077
PATH="/usr/local/sbin:/usr/sbin:/sbin:${'$'}{PATH:-/usr/bin:/bin}"
export PATH
TOKEN="${'$'}1"
case "${'$'}TOKEN" in ''|*[!0-9a-fA-F]*) exit 44 ;; esac
BAK="/etc/ssh/.gravityssh-bak.${'$'}{TOKEN}"
[ -d "${'$'}BAK" ] || exit 0

HAD_GSSH_DROPIN=0; SOCK_UNIT=""; HAD_SOCK_DROPIN=0; ADDED_UFW=0; ADDED_FWD=0; NEW_PORT=0
[ -f "${'$'}BAK/meta" ] && . "${'$'}BAK/meta"

SSHD_CFG="/etc/ssh/sshd_config"
[ -f "${'$'}BAK/sshd_config" ] && cp -pf -- "${'$'}BAK/sshd_config" "${'$'}SSHD_CFG.gssh.rb" && mv -f -- "${'$'}SSHD_CFG.gssh.rb" "${'$'}SSHD_CFG"
for bf in "${'$'}BAK/conf.d"/*.conf; do
  [ -f "${'$'}bf" ] || continue
  bn="$(basename "${'$'}bf")"
  cp -pf -- "${'$'}bf" "/etc/ssh/sshd_config.d/${'$'}{bn}.gssh.rb" && mv -f -- "/etc/ssh/sshd_config.d/${'$'}{bn}.gssh.rb" "/etc/ssh/sshd_config.d/${'$'}{bn}"
done
if [ "${'$'}HAD_GSSH_DROPIN" = "1" ] && [ -f "${'$'}BAK/00-gravityssh.conf" ]; then
  cp -pf -- "${'$'}BAK/00-gravityssh.conf" /etc/ssh/sshd_config.d/00-gravityssh.conf.gssh.rb && mv -f -- /etc/ssh/sshd_config.d/00-gravityssh.conf.gssh.rb /etc/ssh/sshd_config.d/00-gravityssh.conf
else
  rm -f -- /etc/ssh/sshd_config.d/00-gravityssh.conf
fi
command -v restorecon >/dev/null 2>&1 && restorecon -RF /etc/ssh >/dev/null 2>&1 || true

if [ -n "${'$'}SOCK_UNIT" ]; then
  if [ "${'$'}HAD_SOCK_DROPIN" = "1" ] && [ -f "${'$'}BAK/zz-gravityssh-port.conf" ]; then
    mkdir -p -- "/etc/systemd/system/${'$'}{SOCK_UNIT}.d" && cp -pf -- "${'$'}BAK/zz-gravityssh-port.conf" "/etc/systemd/system/${'$'}{SOCK_UNIT}.d/zz-gravityssh-port.conf"
  else
    rm -f -- "/etc/systemd/system/${'$'}{SOCK_UNIT}.d/zz-gravityssh-port.conf"
  fi
fi

[ "${'$'}ADDED_UFW" = "1" ] && [ "${'$'}NEW_PORT" -gt 0 ] && command -v ufw >/dev/null 2>&1 && ufw delete allow "${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1 || true
if [ "${'$'}ADDED_FWD" = "1" ] && [ "${'$'}NEW_PORT" -gt 0 ] && command -v firewall-cmd >/dev/null 2>&1; then
  firewall-cmd --remove-port="${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1 || true
  firewall-cmd --permanent --remove-port="${'$'}{NEW_PORT}/tcp" >/dev/null 2>&1 || true
fi

if [ -d /run/systemd/system ] && command -v systemctl >/dev/null 2>&1; then
  systemctl daemon-reload >/dev/null 2>&1 || true
  if [ -n "${'$'}SOCK_UNIT" ]; then
    svc="${'$'}{SOCK_UNIT%.socket}.service"
    systemctl stop "${'$'}svc" >/dev/null 2>&1 || true
    systemctl restart "${'$'}SOCK_UNIT" >/dev/null 2>&1 || exit 47
  else
    for cand in sshd.service ssh.service; do
      if systemctl is-active --quiet "${'$'}cand" 2>/dev/null || systemctl status "${'$'}cand" >/dev/null 2>&1; then
        km="$(systemctl show -p KillMode --value "${'$'}cand" 2>/dev/null || true)"
        if [ "${'$'}km" = "control-group" ] || [ "${'$'}km" = "mixed" ]; then
          systemctl reload "${'$'}cand" >/dev/null 2>&1 || systemctl restart "${'$'}cand" >/dev/null 2>&1 || exit 47
        else
          systemctl restart "${'$'}cand" >/dev/null 2>&1 || systemctl reload "${'$'}cand" >/dev/null 2>&1 || exit 47
        fi
        break
      fi
    done
  fi
else
  service sshd restart >/dev/null 2>&1 || service ssh restart >/dev/null 2>&1 || \
    /etc/init.d/sshd restart >/dev/null 2>&1 || /etc/init.d/ssh restart >/dev/null 2>&1 || \
    rc-service sshd restart >/dev/null 2>&1 || true
fi

rm -rf -- "${'$'}BAK" 2>/dev/null || true
    """.trimIndent()
}
