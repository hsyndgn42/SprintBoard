#!/bin/sh
# Writes the Maven settings used by the image build. Maven ignores HTTP(S)_PROXY, which OpenShift
# injects into builds on clusters behind a corporate proxy, so the proxy is copied into settings.xml.
set -eu
out="$1"
proxy="${HTTPS_PROXY:-${https_proxy:-${HTTP_PROXY:-${http_proxy:-}}}}"
{
  echo '<settings>'
  if [ -n "${MAVEN_MIRROR_URL:-}" ]; then
    echo "<mirrors><mirror><id>internal</id><mirrorOf>*</mirrorOf><url>${MAVEN_MIRROR_URL}</url></mirror></mirrors>"
  fi
  if [ -n "$proxy" ]; then
    rest="${proxy#*://}"
    rest="${rest%%/*}"
    user=""; pass=""
    case "$rest" in
      *@*) cred="${rest%@*}"; rest="${rest##*@}"; user="${cred%%:*}"; pass="${cred#*:}" ;;
    esac
    host="${rest%:*}"
    port="${rest##*:}"
    [ "$port" = "$host" ] && port=80
    no="${NO_PROXY:-${no_proxy:-}}"
    nonproxy="$(printf '%s' "$no" | sed -e 's/^\./*./' -e 's/,\./|*./g' -e 's/,/|/g')"
    echo '<proxies>'
    for protocol in https http; do
      echo "<proxy><id>cluster-${protocol}</id><active>true</active><protocol>${protocol}</protocol><host>${host}</host><port>${port}</port>"
      if [ -n "$user" ]; then echo "<username>${user}</username><password>${pass}</password>"; fi
      echo "<nonProxyHosts>${nonproxy}</nonProxyHosts></proxy>"
    done
    echo '</proxies>'
    echo "Maven proxy: ${host}:${port}" >&2
  else
    echo "Maven proxy: none (HTTPS_PROXY is not set)" >&2
  fi
  echo '</settings>'
} > "$out"
