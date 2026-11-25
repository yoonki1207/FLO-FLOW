#!/usr/bin/env bash
# secret-guard.sh: Claude Code hook that keeps secrets out of the session.
#
# PreToolUse (Bash):       deny commands that name a secret file or dump the
#                          environment.
# PostToolUse (all tools): look for secrets in the tool output. If one shows
#                          up, tell Claude to report it and alert the user on
#                          screen and with a macOS notification. It also asks
#                          Claude Code to redact the output, but v2.1.323
#                          ignores that for built-in tools (tested), so Claude
#                          still sees the secret.
#
# Registered in .claude/settings.json. The rules it enforces are in the
# "Secrets" section of CLAUDE.md. Messages never include a secret value.

set -u

# Without jq the hook can't parse its input. Fail open: the permissions.deny
# rules in .claude/settings.json still apply.
command -v jq >/dev/null 2>&1 || exit 0

input=$(cat)
event=$(printf '%s' "$input" | jq -r '.hook_event_name // empty')
tool=$(printf '%s' "$input" | jq -r '.tool_name // empty')

# Secret file paths, matched against command text and file paths.
# Mirrors permissions.deny in .claude/settings.json.
path_patterns=(
  '(^|[^A-Za-z0-9_.-])\.env($|[^A-Za-z0-9_-])'                   # .env, .env.local, dir/.env
  '[A-Za-z0-9_*-]\.env($|[^A-Za-z0-9_.-])'                       # app.env, *.env
  '(^|[^A-Za-z0-9])id_(rsa|dsa|ecdsa|ed25519)'                   # SSH private keys
  '[A-Za-z0-9_*-]\.(pem|key|p12|pfx|jks|keystore)($|[^A-Za-z0-9_.-])'
  '(^|[^A-Za-z0-9_.-])secrets/'
  'credentials\.json'
  '(^|[^A-Za-z0-9_.-])\.(netrc|pgpass|npmrc)($|[^A-Za-z0-9_-])'
  '(^|[^A-Za-z0-9_.-])\.(ssh|aws|gnupg|kube)($|[^A-Za-z0-9_-])'
  '\.config/gh($|[^A-Za-z0-9_-])'
  '\.docker/config\.json'
)
path_re=$(IFS='|'; printf '%s' "${path_patterns[*]}")

names_secret_path() {
  printf '%s\n' "$1" | grep -Eq -- "$path_re"
}

# A bare command that prints every environment variable, as its own
# segment of a pipeline or command list.
dumps_environment() {
  printf '%s\n' "$1" |
    awk '{ gsub(/&&|\|\||;|\||\$\(|\(|\)|`/, "\n"); print }' |
    sed -E 's/^[[:space:]]+//; s/[[:space:]]+$//' |
    grep -Eqx '(env|printenv|export|export -p|set|declare -p|declare -x)'
}

# Show a macOS notification in the background. Text goes in through argv,
# so it is never parsed as AppleScript.
notify() {
  command -v osascript >/dev/null 2>&1 || return 0
  (osascript - "$1" "$2" >/dev/null 2>&1 <<'APPLESCRIPT'
on run argv
  display notification (item 1 of argv) with title (item 2 of argv) sound name "Basso"
end run
APPLESCRIPT
  ) &
}

pre_bash() {
  local cmd
  cmd=$(printf '%s' "$input" | jq -r '.tool_input.command // empty')
  [ -n "$cmd" ] || exit 0

  # Code that reads a variable by name (process.env.X) is not a file read.
  local scan
  scan=$(printf '%s' "$cmd" | sed -E 's/(process|import\.meta|Deno)\.env//g')

  if names_secret_path "$scan" || dumps_environment "$scan"; then
    jq -n '{
      hookSpecificOutput: {
        hookEventName: "PreToolUse",
        permissionDecision: "deny",
        permissionDecisionReason: "secret-guard blocked this command because it names a secret file or dumps environment variables (see the Secrets section in CLAUDE.md). Do not retry with another tool, script, or path. If the task needs a secret value, ask the user. If the command only mentions the name (for example, in a commit message), reword it to say \"env files\" instead."
      },
      systemMessage: "[secret-guard] 비밀 파일이나 환경 변수를 읽으려는 Bash 명령을 막았습니다."
    }'
  fi
  exit 0
}

post_any() {
  local file output types=()
  file=$(printf '%s' "$input" | jq -r '.tool_input.file_path // .tool_input.notebook_path // .tool_input.path // empty')
  # Every string in the tool response, one per line, capped at 5 MB.
  output=$(printf '%s' "$input" | jq -r '[.tool_response | .. | strings] | join("\n")' | head -c 5000000)

  has() { printf '%s\n' "$output" | grep -Eq -- "$1"; }

  has '-----BEGIN ([A-Z0-9]+ )*PRIVATE KEY-----'                  && types+=("private key")
  has '(^|[^A-Z0-9])(AKIA|ASIA)[A-Z0-9]{16}($|[^A-Z0-9])'         && types+=("AWS access key")
  has '(^|[^A-Za-z0-9_])gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{50,}' && types+=("GitHub token")
  has 'sk-ant-[A-Za-z0-9_-]{20,}'                                 && types+=("Anthropic API key")
  has '(^|[^A-Za-z0-9_-])sk-(proj-|svcacct-)?[A-Za-z0-9_-]{32,}'  && [[ "${types[*]-}" != *Anthropic* ]] && types+=("OpenAI API key")
  has 'xox[abprs]-[A-Za-z0-9-]{10,}'                              && types+=("Slack token")
  has '[sr]k_live_[A-Za-z0-9]{20,}'                               && types+=("Stripe key")
  has 'AIza[0-9A-Za-z_-]{35}'                                     && types+=("Google API key")
  # Lines from an env file, as grep prints them: path:[line:]NAME=value
  has '\.env(\.[A-Za-z0-9_-]+)*:([0-9]+[:-])?[[:space:]]*(export[[:space:]]+)?[A-Za-z_][A-Za-z0-9_]*=' && types+=("env file content")
  # A file tool that reached a secret path despite permissions.deny.
  if [ -n "$file" ] && [ "$tool" != "Glob" ] && names_secret_path "$file"; then
    types+=("secret file")
  fi

  [ "${#types[@]}" -gt 0 ] || exit 0

  local list where=""
  list=$(IFS=','; printf '%s' "${types[*]}" | sed 's/,/, /g')
  [ -n "$file" ] && where=" (file: $file)"

  notify "$tool 출력에서 $list 감지. 키를 교체하세요." "Claude Code: 비밀 정보 감지"

  jq -n --arg tool "$tool" --arg list "$list" --arg where "$where" '{
    systemMessage: "[secret-guard] 경고: \($tool) 출력에서 비밀 정보(\($list))가 감지되었습니다\($where). 값은 표시하지 않습니다. 해당 키를 교체(rotate)하세요.",
    hookSpecificOutput: {
      hookEventName: "PostToolUse",
      additionalContext: "secret-guard detected \($list) in the output of \($tool)\($where). Treat the secret as exposed. Stop and tell the user now in a message: which file or tool it came from, what kind of secret it is (never the value), and that it should be rotated. Do not repeat, store, or use the value.",
      # Ignored by v2.1.323 for built-in tools; kept for versions that honor it.
      updatedToolOutput: "[secret-guard] Output redacted: it contained \($list). The user has been alerted."
    }
  }'
  exit 0
}

case "$event" in
  PreToolUse)  [ "$tool" = "Bash" ] && pre_bash ;;
  PostToolUse) post_any ;;
esac
exit 0
