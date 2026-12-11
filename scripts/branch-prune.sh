#!/usr/bin/env bash
# 分支盘点（#425）：把 2026-12-02 / 2026-12-11 两次手工重跑的流程收成脚本。
#
#   ./scripts/branch-prune.sh            # dry-run，只打印表
#   ./scripts/branch-prune.sh --apply    # 删除已合并 / squash 已落地的分支与其 worktree
#   ./scripts/branch-prune.sh --no-fetch # 跳过 git fetch（按现有 origin/* 引用盘点）
#
# 判据（按顺序）：
#   1. merged            git merge-base --is-ancestor <ref> origin/dev
#   2. squash-landed     git cherry origin/dev <ref> 输出全为 '-'
#                        多提交分支 squash 后逐提交 patch-id 全对不上（git cherry 会整片报 '+'），
#                        所以补一条累计判据：分支累计 diff 的 patch-id 等于 origin/dev 上某个
#                        非合并提交的 patch-id。没有这条，所有多提交 PR 都会被误报成独占内容。
#   3. HAS-UNIQUE-CONTENT 以上都不成立：不删，只列出来交给人工决定是否开 PR 补回。
#
# 保护：main / dev / HEAD 是**硬编码白名单**，写死在四处（统计、worktree 判定、本地删除、
# 远端删除），不是变量过滤。删除循环各自带字面量，而不是复用统计阶段过滤后的候选串——
# 2026-12-11 那次盘点把 main 塞进了 `git branch -D` 的循环，删掉了本地 main（未丢内容，
# 事后 `git branch main origin/main` 恢复）。这条事故是白名单硬编码的理由，
# scripts/branch-prune-selftest.mjs 用「把 main 从白名单拿掉」的注入用例证明它有判别力。
set -euo pipefail

usage() {
  printf 'Usage: %s [--dry-run|--apply] [--no-fetch]\n' "$0" >&2
  printf '  默认 dry-run；--apply 才执行删除（本地与远端）。\n' >&2
}

mode='dry-run'
fetch=1
for arg in "$@"; do
  case "$arg" in
    --apply) mode='apply' ;;
    --dry-run) mode='dry-run' ;;
    --no-fetch) fetch=0 ;;
    -h | --help)
      usage
      exit 0
      ;;
    *)
      printf 'ERROR: 未知参数 %s\n' "$arg" >&2
      usage
      exit 2
      ;;
  esac
done

repo_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd -P)
cd "$repo_root"

# 当前检出分支与当前检出目录同样不能删：把 origin/dev 直接检出成主题分支是常见状态
# （本地分支没有独占提交时会被判成 merged），删掉它会让人丢失当前工作区上下文；
# 当前 worktree 被 remove 掉更糟——脚本正跑在里面。两者都是运行期状态，与
# main/dev 的硬编码白名单分开：白名单防的是「固定名字被误删」，这里防的是「删自己」。
current_branch=$(git symbolic-ref --short HEAD 2> /dev/null || true)

base_ref='origin/dev'

if ! git rev-parse --verify --quiet "$base_ref" > /dev/null; then
  printf 'ERROR: 缺少 %s：先 git fetch origin，或给远端加上 origin 后重跑\n' "$base_ref" >&2
  exit 1
fi

if [ "$fetch" -eq 1 ]; then
  # fetch 失败不中止：陈旧引用只会让「已合并」判不出来（少删），不会让人误删。
  if ! git fetch --all --prune --quiet; then
    printf 'WARN: git fetch 失败，按现有 %s 引用盘点（宁可少删，不可误删）\n' "$base_ref" >&2
  fi
fi

# origin/dev 上每个非合并提交的 patch-id，用于「多提交分支已 squash 落地」的累计判据。
# 写成临时文件而不是变量：judge 在 `$(...)` 子 shell 里调用，函数级变量缓存跨不过进程边界，
# 每个分支都会重算一遍全历史 patch-id（实测 10 个分支 13 秒）。
#
# 惰性装载：干净仓库上一个非 merged 分支都没有，不该白付这一次全历史 diff。
base_patch_ids_file=''
cleanup_patch_ids() {
  if [ -n "$base_patch_ids_file" ]; then
    rm -f "$base_patch_ids_file"
    base_patch_ids_file=''
  fi
}
# INT/TERM 要显式退出：只挂 cleanup 时，中断信号处理后脚本会继续往下跑，
# 半途中断的盘点会接着执行删除循环。
on_signal() {
  cleanup_patch_ids
  exit 130
}
trap cleanup_patch_ids EXIT
trap on_signal INT TERM

load_base_patch_ids() {
  [ -n "$base_patch_ids_file" ] && return 0
  base_patch_ids_file=$(mktemp "${TMPDIR:-/tmp}/branch-prune-patch-ids.XXXXXX")
  git log --no-merges -p "$base_ref" \
    | git patch-id --stable \
    | cut -d' ' -f1 \
    | sort -u > "$base_patch_ids_file"
}

judge() {
  local ref="$1"
  local cherry_out merge_base branch_patch_id

  if git merge-base --is-ancestor "$ref" "$base_ref" 2> /dev/null; then
    printf 'merged'
    return 0
  fi

  # cherry 空输出 = 分支没有 base 之外的提交，内容已全部落地。
  cherry_out=$(git cherry "$base_ref" "$ref" 2> /dev/null || true)
  if [ -z "$cherry_out" ] || ! printf '%s\n' "$cherry_out" | grep -qv '^-'; then
    printf 'squash-landed'
    return 0
  fi

  load_base_patch_ids
  merge_base=$(git merge-base "$base_ref" "$ref" 2> /dev/null || true)
  if [ -n "$merge_base" ]; then
    branch_patch_id=$(git diff "$merge_base" "$ref" | git patch-id --stable | cut -d' ' -f1)
    if [ -n "$branch_patch_id" ] && grep -qx "$branch_patch_id" "$base_patch_ids_file"; then
      printf 'squash-landed'
      return 0
    fi
  fi

  printf 'HAS-UNIQUE-CONTENT'
}

# 本地与远端**分别判状态**：同名两边指向不同提交时，只按本地判一次会把远端多出来的
# 未合并提交一起删掉（真实的误删，不只是少删）。两边状态不同就降级成
# HAS-UNIQUE-CONTENT 只列不删——脚本的不变量是「宁可少删，不可误删」。
status_of() {
  local ref="$1"
  if git show-ref --verify --quiet "$ref"; then
    judge "$ref"
  else
    printf ''
  fi
}

# 本地分支与远端分支取并集：同一名字在两边各判一次状态，删除时两边分别处理。
branches=$(
  {
    git for-each-ref --format='%(refname:short)' refs/heads
    git for-each-ref --format='%(refname:short)' refs/remotes/origin | sed -n 's#^origin/##p'
  } | grep -vx 'HEAD' | sort -u
)

protected_seen=''
local_candidates=''
remote_candidates=''
unique_rows=''
current_lines=''
landed_count=0

printf 'branch\tstatus\tlast commit\n'

# 逐个分支判状态。保护分支在统计阶段就跳过，删除阶段会再跳一次（两处都硬编码）。
while IFS= read -r branch; do
  [ -n "$branch" ] || continue
  case "$branch" in
    main | dev | HEAD)
      protected_seen="${protected_seen:+${protected_seen}, }${branch}"
      continue
      ;;
  esac

  local_ref="refs/heads/${branch}"
  remote_ref="refs/remotes/origin/${branch}"
  local_status=$(status_of "$local_ref")
  remote_status=$(status_of "$remote_ref")

  if [ -n "$local_status" ] && [ -n "$remote_status" ] && [ "$local_status" != "$remote_status" ]; then
    status='HAS-UNIQUE-CONTENT'
    detail="本地 ${local_status} / 远端 ${remote_status}"
  else
    status=${local_status:-$remote_status}
    detail=''
  fi

  # 展示用的提交取本地优先；只有远端存在时退回远端引用。
  display_ref=$local_ref
  [ -n "$local_status" ] || display_ref=$remote_ref

  if [ -n "$detail" ]; then
    printf '%s\t%s\t%s（%s）\n' \
      "$branch" "$status" "$(git log -1 --format='%ad %s' --date=short "$display_ref")" "$detail"
  else
    printf '%s\t%s\t%s\n' \
      "$branch" "$status" "$(git log -1 --format='%ad %s' --date=short "$display_ref")"
  fi

  if [ "$status" = 'HAS-UNIQUE-CONTENT' ]; then
    unique_rows="${unique_rows}${branch}"$'\n'
    continue
  fi

  if [ -n "$current_branch" ] && [ "$branch" = "$current_branch" ]; then
    current_lines="${current_lines}${branch}"$'\n'
  fi

  landed_count=$((landed_count + 1))
  if [ -n "$local_status" ] \
    && { [ -z "$current_branch" ] || [ "$branch" != "$current_branch" ]; }; then
    local_candidates="${local_candidates}${branch}"$'\n'
  fi
  if [ -n "$remote_status" ]; then
    remote_candidates="${remote_candidates}${branch}"$'\n'
  fi
done <<< "$branches"

# worktree 盘点：`git worktree list` 首条永远是主检出，跳过；其余目录按其分支的落地状态决定。
# 主检出留给人工与其他会话（AGENTS.md「编排与集成」），脚本不碰。
worktrees_to_remove=''
worktree_report=''
# 脚本所在的 worktree 自己不能删：`git worktree remove --force` 会把正在执行的目录拆掉。
self_worktree=$(CDPATH= cd -- "$repo_root" && pwd -P)
first_entry=1
wt_path=''
while IFS= read -r line; do
  case "$line" in
    'worktree '*)
      wt_path=${line#worktree }
      if [ "$first_entry" -eq 1 ]; then
        first_entry=0
        wt_path=''
      fi
      ;;
    'branch refs/heads/'*)
      wt_branch=${line#branch refs/heads/}
      if [ -n "$wt_path" ] && [ "$wt_path" != "$self_worktree" ]; then
        case "$wt_branch" in
          main | dev | HEAD) ;;
          *)
            wt_ref="refs/heads/${wt_branch}"
            if git show-ref --verify --quiet "$wt_ref"; then
              case "$(judge "$wt_ref")" in
                merged | squash-landed)
                  worktrees_to_remove="${worktrees_to_remove}${wt_path}"$'\t'"${wt_branch}"$'\n'
                  worktree_report="${worktree_report}  ${wt_path}  (${wt_branch})"$'\n'
                  ;;
              esac
            fi
            ;;
        esac
      fi
      wt_path=''
      ;;
    'detached' | 'bare' | '') wt_path='' ;;
  esac
done < <(git worktree list --porcelain)

protected_note=${protected_seen:-无}
printf '\n跳过保护分支（硬编码白名单，永不删除）：%s\n' "$protected_note"

if [ -n "$unique_rows" ]; then
  printf '留给人工（HAS-UNIQUE-CONTENT，不删除）：%s\n' "$(printf '%s' "$unique_rows" | paste -sd' ' -)"
fi

if [ -n "$current_lines" ]; then
  printf '跳过当前检出分支（删它等于丢掉当前工作区）：%s\n' \
    "$(printf '%s' "$current_lines" | paste -sd' ' -)"
fi

if [ -n "$worktree_report" ]; then
  printf 'worktree 待清理（对应分支已落地）：\n%s' "$worktree_report"
fi

if [ -n "$remote_candidates" ]; then
  if [ "$mode" = 'apply' ]; then
    remote_header='远端删除（已执行）'
  else
    remote_header='远端删除（--apply 时执行）'
  fi
  printf '%s：\n' "$remote_header"
  while IFS= read -r branch; do
    [ -n "$branch" ] || continue
    printf '  git push origin --delete %s\n' "$branch"
  done <<< "$remote_candidates"
fi

if [ "$landed_count" -eq 0 ]; then
  if [ -n "$unique_rows" ]; then
    printf '汇总：没有可删除的分支（其余分支有独占内容，见上）\n'
  else
    printf '汇总：没有可删除的分支（干净仓库）\n'
  fi
  exit 0
fi

printf '汇总：%d 个可删分支' "$landed_count"

if [ "$mode" = 'dry-run' ]; then
  printf '（dry-run，加 --apply 执行删除）\n'
  exit 0
fi

printf '（--apply 执行中）\n'

failures=0

# 顺序：先拆 worktree（分支被某个 worktree 占着时 git branch -D 会失败），再删本地，最后删远端。
if [ -n "$worktrees_to_remove" ]; then
  while IFS=$'\t' read -r wt_path wt_branch; do
    [ -n "$wt_path" ] || continue
    if git worktree remove --force "$wt_path"; then
      printf 'worktree 已移除：%s (%s)\n' "$wt_path" "$wt_branch"
    else
      printf 'WARN: worktree 移除失败：%s\n' "$wt_path" >&2
      failures=$((failures + 1))
    fi
  done <<< "$worktrees_to_remove"
fi

if [ -n "$local_candidates" ]; then
  while IFS= read -r branch; do
    [ -n "$branch" ] || continue
    # 硬编码白名单：与统计阶段同一份，重复写死是有意的（事故就出在删除循环漏了这一层）。
    case "$branch" in
      main | dev | HEAD) continue ;;
    esac
    if git branch -D "$branch"; then
      printf '本地分支已删除：%s\n' "$branch"
    else
      printf 'WARN: 本地分支删除失败：%s\n' "$branch" >&2
      failures=$((failures + 1))
    fi
  done <<< "$local_candidates"
fi

if [ -n "$remote_candidates" ]; then
  while IFS= read -r branch; do
    [ -n "$branch" ] || continue
    case "$branch" in
      main | dev | HEAD) continue ;;
    esac
    if git push --quiet origin --delete "$branch"; then
      # push --delete 通常会顺手删掉本地 remote-tracking 引用；--no-fetch 或老版本 git 下
      # 不一定，显式清一次让「远端分支已消失」在本地引用上也成立。
      git update-ref -d "refs/remotes/origin/${branch}" 2> /dev/null || true
      printf '远端分支已删除：origin/%s\n' "$branch"
    else
      printf 'WARN: 远端分支删除失败：origin/%s\n' "$branch" >&2
      failures=$((failures + 1))
    fi
  done <<< "$remote_candidates"
fi

if [ "$failures" -gt 0 ]; then
  printf 'ERROR: %d 处删除失败，按上面的 WARN 处理\n' "$failures" >&2
  exit 1
fi
