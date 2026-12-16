#!/usr/bin/env bash
# 共通基盤を停止する。-v を付けるとボリュームも削除する（データ初期化）。
source "$(dirname "$0")/lib/common.sh"
compose down "$@"
