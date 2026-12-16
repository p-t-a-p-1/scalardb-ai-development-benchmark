#!/usr/bin/env bash
# 公開用のコピーを作る。元のファイルは変更しない。
#
#   scripts/export-public.sh [出力先]     （省略時: ../_public/<プロジェクト名>）
#
# 1. .gitignore の対象（ライセンスキー、.env、生成物、作業領域など）を除いたファイルだけをコピーする。
#    git の除外ルールをそのまま使うため、プロジェクトの外に一時的な git ディレクトリを作る（プロジェクトは変更しない）。
# 2. コピー内のローカルの絶対パスとユーザー名を置き換える。
#    <プロジェクトのルート> → <repo>、<キットのフォルダ> → <workspace>、$HOME → ~、残ったユーザー名 → user
#    .tar.gz は展開して中身も置き換え、作り直す。
# 3. 検査: ユーザー名・$HOME・ライセンスキーの断片が残っていれば失敗する。
set -euo pipefail
SRC="$(cd "$(dirname "$0")/.." && pwd)"
NAME="$(basename "$SRC")"
KIT="$(dirname "$SRC")"
DEST="${1:-$KIT/_public/$NAME}"
USER_NAME="$(id -un)"
HOME_DIR="$HOME"

case "$DEST" in "$SRC"|"$SRC"/*) echo "出力先をプロジェクトの中にはできません: $DEST" >&2; exit 2 ;; esac
if [[ -e "$DEST" ]]; then
  [[ -f "$DEST/.public-export" ]] || { echo "既存の $DEST はこのスクリプトの出力ではないため上書きしません" >&2; exit 2; }
  # 公開リポジトリの .git は残し、それ以外を作り直す（削除したファイルも反映される）
  find "$DEST" -mindepth 1 -maxdepth 1 ! -name .git -exec rm -rf {} +
fi
mkdir -p "$DEST"

# 1. .gitignore を反映したファイル一覧
GD="$(mktemp -d)"; TMP="$(mktemp -d)"
trap 'rm -rf "$GD" "$TMP"' EXIT
git --git-dir="$GD" --work-tree="$SRC" init -q
git --git-dir="$GD" --work-tree="$SRC" ls-files --others --exclude-standard -z > "$TMP/files"
tar -C "$SRC" --null -T "$TMP/files" -cf - | tar -C "$DEST" -xf -
touch "$DEST/.public-export"
echo "コピー: $(tr -cd '\0' < "$TMP/files" | wc -c | tr -d ' ') ファイル → $DEST"

# 2. 置き換え（長いパスから順に）
sanitize_tree() {
  local dir="$1"
  grep -rlI --null -e "$USER_NAME" "$dir" 2>/dev/null | xargs -0 -r perl -pi -e '
    BEGIN { ($src, $kit, $home, $user) = @ENV{qw(EXP_SRC EXP_KIT EXP_HOME EXP_USER)}; }
    s/\Q$src\E/<repo>/g; s/\Q$kit\E/<workspace>/g; s/\Q$home\E/~/g; s/\b\Q$user\E\b/user/g;' || true
}
export EXP_SRC="$SRC" EXP_KIT="$KIT" EXP_HOME="$HOME_DIR" EXP_USER="$USER_NAME"
sanitize_tree_excl_git() { local d; for d in "$DEST"/* "$DEST"/.[!.]*; do [[ -e "$d" && "$(basename "$d")" != .git ]] && sanitize_tree "$d"; done; return 0; }
sanitize_tree_excl_git
n_tar=0
while IFS= read -r -d '' t; do
  x="$TMP/tar"; rm -rf "$x"; mkdir -p "$x"
  tar xzf "$t" -C "$x"
  if grep -rqI -e "$USER_NAME" "$x" 2>/dev/null; then
    sanitize_tree "$x"
    tar czf "$t" -C "$x" .
    n_tar=$((n_tar + 1))
  fi
done < <(find "$DEST" -path "$DEST/.git" -prune -o -name '*.tar.gz' -print0)
echo "置き換えたアーカイブ: $n_tar"

# 3. 検査
fail=0
if grep -rlI --exclude-dir=.git -e "$USER_NAME" -e "$HOME_DIR" "$DEST" >/dev/null 2>&1; then
  echo "NG: ユーザー名かホームのパスが残っています:" >&2; grep -rlI --exclude-dir=.git -e "$USER_NAME" -e "$HOME_DIR" "$DEST" | head >&2; fail=1
fi
while IFS= read -r -d '' t; do
  if tar xzOf "$t" 2>/dev/null | grep -qaF -e "$USER_NAME"; then echo "NG: アーカイブ内に残っています: $t" >&2; fail=1; fi
done < <(find "$DEST" -path "$DEST/.git" -prune -o -name '*.tar.gz' -print0)
for f in "$SRC"/config/*.local.properties; do
  [[ -f "$f" ]] || continue
  while IFS= read -r frag; do
    [[ -n "$frag" ]] || continue
    if grep -rqF --exclude-dir=.git -- "$frag" "$DEST"; then echo "NG: ライセンス情報の断片が含まれています（${f}）" >&2; fail=1; fi
  done < <(grep -oE '[A-Za-z0-9+/_-]{40,}' "$f" | cut -c1-30 | sort -u)
done
[[ $fail -eq 0 ]] || { echo "公開用コピーの検査に失敗しました。$DEST を公開しないでください。" >&2; exit 1; }
echo "検査OK: ユーザー名・ホームのパス・ライセンス情報は含まれていません"
