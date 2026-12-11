#!/usr/bin/env bash
# 分支盘点（#425）：把 2026-12-02 / 2026-12-11 两次手工重跑的流程收成脚本。
#
#   ./scripts/branch-prune.sh            # dry-run，只打印表
#   ./scripts/branch-prune.sh --apply    # 删除已合并 / squash 已落地的分支与其 worktree
#   ./scripts/branch-prune.sh --no-fetch # 跳过 git fetch（按现有 origin/* 引用盘点）
#
# 远端删除只在成功的 fetch 之后进行：陈旧引用会把已合并判定算错，而 push --delete
# 删的是真远端。--no-fetch 与 fetch 失败时整段禁用远端删除并注明原因，本地删除照常。
#
# 判据（按顺序）：
#   1. merged            git merge-base --is-ancestor <ref> origin/dev
#   2. squash-landed     分支相对 merge-base 改过/删过的每个文件，在 origin/dev 上逐项相同
#                        （blob + mode，`git diff --raw -z --no-renames` 驱动，兼容非 ASCII 路径）。
#                        不用 `git cherry` 作结论：它只回答「补丁出现过没有」，dev 先 squash
#                        落地再 revert 时仍报已应用，而内容已经不在 dev 上。也不用 patch-id：
#                        它同样只看历史，落地后 revert 再重做会命中旧提交。
#   3. HAS-UNIQUE-CONTENT 以上都不成立：不删，只列出来交给人工决定是否开 PR 补回。
#                        本地与远端同名分支**分别判**；两边状态不同（本地已落地、远端还被
#                        追加了提交）同样降级到这里，表格里注明「本地 X / 远端 Y」。
#                        只按一侧判会把另一侧的未合并提交删掉，那是真实误删。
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

# 临时文件（NUL 分隔的候选列表、diff 输出）：bash 变量存不了 NUL，必须落盘。
# 统一在退出与中断时清理；中断要显式 exit，否则信号处理后脚本会继续往下跑删除循环。
temp_files=''
cleanup_temp_files() {
  [ -n "$temp_files" ] || return 0
  # shellcheck disable=SC2086  # 有意按空白切分这份路径清单
  rm -f $temp_files
  temp_files=''
}
on_signal() {
  cleanup_temp_files
  exit 130
}
trap cleanup_temp_files EXIT
trap on_signal INT TERM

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
  # fetch 失败不中止，但会把「远端删除」整段关掉（见下面 remote_delete_allowed）：
  # 陈旧的 origin/* 会让已合并判定失真，而 `git push origin --delete` 删的是真远端。
  if git fetch --all --prune --quiet; then
    remote_delete_allowed=1
    remote_delete_note=''
  else
    remote_delete_allowed=0
    remote_delete_note='git fetch 失败，按现有引用盘点；远端删除已禁用（引用可能陈旧，删远端会丢未拉取的提交）'
    printf 'WARN: %s\n' "$remote_delete_note" >&2
  fi
else
  remote_delete_allowed=0
  remote_delete_note='--no-fetch 离线盘点：远端删除已禁用（引用可能陈旧，删远端会丢未拉取的提交）'
fi

content_landed() {
  local ref="$1" merge_base="$2" meta path branch_blob base_blob branch_mode base_mode
  # 分支相对 merge-base 改过的每个文件，当前在 origin/dev 上必须与分支侧**逐项相同**。
  # 用内容比对而不是 patch-id：patch-id 只说明「历史上出现过同一处改动」，dev 上落地后
  # 又 revert 时会命中旧 patch-id，把仍有独占内容的分支判成已落地。
  #
  # `--raw -z` 的格式是**两条 NUL 记录**：先 ":<src_mode> <dst_mode> <src_sha> <dst_sha>
  # <status>"，再是 path。不是「一条记录里用 \t 接路径」——按 \t 切会在无制表符时原样
  # 返回整条元数据、在路径含 \t 时把路径截断，两种情况都让 rev-parse 两侧成空而误判 landed。
  #
  # `--no-renames` 不可省：改名会被折叠成「新增目标文件」，源文件的删除不进清单，
  # 而 dev 独立新增了同名同内容的目标文件时，删除意图就被吞掉。
  #
  # diff 的输出先落到变量并检查退出码：`done < <(git diff …)` 的失败不进函数，
  # 进程替换出错时两个循环体都不执行、函数直接 return 0 —— 任何让 diff 失败的环境
  # （损坏对象、partial clone、包装脚本）都会把有独占内容的分支判成已落地。
  # diff 的输出必须落临时文件：bash 变量存不了 NUL，`$(git diff -z)` 会静默吞掉分隔符。
  # 用文件同时能拿到退出码——`done < <(git diff …)` 的失败不进函数，进程替换出错时
  # 循环体不执行、函数直接 return 0，任何让 diff 失败的环境（损坏对象、partial clone、
  # 包装脚本）都会把有独占内容的分支判成已落地。
  local diff_file
  diff_file=$(mktemp "${TMPDIR:-/tmp}/branch-prune-diff.XXXXXX")
  temp_files="${temp_files} ${diff_file}"
  if ! git diff --no-renames --raw -z "$merge_base" "$ref" > "$diff_file"; then
    return 1
  fi

  while IFS= read -r -d '' meta && IFS= read -r -d '' path; do
    branch_blob=$(git rev-parse --verify --quiet "$ref:${path}" || true)
    base_blob=$(git rev-parse --verify --quiet "$base_ref:${path}" || true)
    if [ "$branch_blob" != "$base_blob" ]; then return 1; fi
    # 只比 blob 会漏掉 chmod：两边内容相同但可执行位不同时，dev 上的 mode 是丢失的意图。
    branch_mode=$(git ls-tree "$ref" -- "$path" | cut -d' ' -f1)
    base_mode=$(git ls-tree "$base_ref" -- "$path" | cut -d' ' -f1)
    if [ "$branch_mode" != "$base_mode" ]; then return 1; fi
  done < "$diff_file"

  # 分支删掉的文件，dev 上必须也已不存在（否则那是未被落地的删除意图）。
  if ! git diff --no-renames --raw -z --diff-filter=D "$merge_base" "$ref" > "$diff_file"; then
    return 1
  fi

  local deleted_verdict=0
  while IFS= read -r -d '' meta && IFS= read -r -d '' path; do
    if [ -n "$(git rev-parse --verify --quiet "$base_ref:${path}" || true)" ]; then
      deleted_verdict=1
      break
    fi
  done < "$diff_file"

  return "$deleted_verdict"
}

judge() {
  local ref="$1"
  local merge_base

  if git merge-base --is-ancestor "$ref" "$base_ref" 2> /dev/null; then
    printf 'merged'
    return 0
  fi

  merge_base=$(git merge-base "$base_ref" "$ref" 2> /dev/null || true)
  if [ -z "$merge_base" ]; then
    printf 'HAS-UNIQUE-CONTENT'
    return 0
  fi

  # 以「dev 当前内容」收口，而不是以 `git cherry` 为准。cherry 只回答「这些补丁出现过没有」：
  # dev 先 squash 落地、再 revert 时，分支保留的原提交仍被判已应用（patch 确实出现过），
  # 但内容此刻已经不在 dev 上——按 cherry 直接早返回就会把唯一副本删掉。
  if content_landed "$ref" "$merge_base"; then
    printf 'squash-landed'
    return 0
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
#
# 远端用 `%(refname)` 全名再去前缀：`%(refname:short)` 对符号引用
# `refs/remotes/origin/HEAD` 输出的是 `origin`（不是 `origin/HEAD`），
# `sed 's#^origin/##'` 匹配不上，`grep -vx HEAD` 也过滤不掉，表格会多出一条伪分支。
branches=$(
  {
    git for-each-ref --format='%(refname)' refs/heads | sed -n 's#^refs/heads/##p'
    git for-each-ref --format='%(refname)' refs/remotes/origin | sed -n 's#^refs/remotes/origin/##p'
  } | grep -vx 'HEAD' | sort -u
)

protected_seen=''
local_candidates=''
remote_candidates=''
remote_skipped=''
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
    # 当前检出分支整条跳过（本地与远端都不动）：只跳本地会留下「本地还在、远端没了」的
    # 自相矛盾状态，下次 push 还会把它建回来。
    continue
  fi

  landed_count=$((landed_count + 1))
  if [ -n "$local_status" ]; then
    local_candidates="${local_candidates}${branch}"$'\n'
  fi
  if [ -n "$remote_status" ] && [ "$remote_delete_allowed" -eq 1 ]; then
    # 带上 fetch 时观测到的远端 SHA：删除用 `--force-with-lease` 钉住它，
    # 防止 fetch 与 push --delete 之间别人推上来的提交被顺手删掉。
    remote_sha=$(git rev-parse --verify --quiet "$remote_ref" 2> /dev/null || true)
    remote_candidates="${remote_candidates}${branch} ${remote_sha}"$'\n'
  elif [ -n "$remote_status" ]; then
    remote_skipped="${remote_skipped}${branch}"$'\n'
  fi
done <<< "$branches"

# worktree 盘点：首条永远是主检出，跳过；其余目录按其分支的落地状态决定。
# 主检出留给人工与其他会话（AGENTS.md「编排与集成」），脚本不碰。
#
# 必须用 `--porcelain -z`：默认输出是「每行一个字段」的文本格式，路径含 \t 或 \n 时
# 会被下一行拼进来、或被当成分隔符，拼出的路径可能恰好等于另一个真实 worktree 的路径，
# 于是 `git worktree remove --force` 拆错的目录。那个目录里被 gitignore 的 node_modules
# 与 .env* 不会进 git，拆掉就永久没了。
#
# 候选列表同样用 NUL 分隔写临时文件：路径与分支名都可能含空格，用 \t 或换行拼接再切
# 一样会错位。
worktrees_to_remove_file=$(mktemp "${TMPDIR:-/tmp}/branch-prune-wt.XXXXXX")
temp_files="${temp_files} ${worktrees_to_remove_file}"
worktree_report=''
dirty_worktrees=''
# 脚本所在的 worktree 自己不能删：`git worktree remove --force` 会把正在执行的目录拆掉。
self_worktree=$(CDPATH= cd -- "$repo_root" && pwd -P)
wt_path=''
wt_branch=''
wt_first=1
while IFS= read -r -d '' field; do
  case "$field" in
    '')
      # 空字段 = 一条 worktree 记录结束。
      if [ "$wt_first" -eq 1 ]; then
        wt_first=0
      elif [ -n "$wt_path" ] && [ "$wt_path" != "$self_worktree" ]; then
        case "$wt_branch" in
          main | dev | HEAD) ;;
          '')
            # detached / bare：没有分支可判，不动。
            ;;
          *)
            wt_ref="refs/heads/${wt_branch}"
            if git show-ref --verify --quiet "$wt_ref"; then
              # 与分支统计同一判据：本地与远端状态不一致（远端还有未合并提交）时不拆。
              wt_local=$(judge "$wt_ref")
              wt_remote=$(status_of "refs/remotes/origin/${wt_branch}")
              if [ -z "$wt_remote" ] || [ "$wt_local" = "$wt_remote" ]; then
                case "$wt_local" in
                  merged | squash-landed)
                    # `worktree remove --force` 会连未提交改动与被 gitignore 的文件一起抹掉。
                    # ignored 必须显式带上：node_modules、.env* 都在 .gitignore 里，默认
                    # `status --porcelain` 看不见它们。命令失败也按「不干净」处理——
                    # 读不到状态时偏向保留，否则权限问题会让它静默删目录。
                    if wt_status=$(git -C "$wt_path" status --porcelain --ignored 2>&1) \
                      && [ -z "$wt_status" ]; then
                      printf '%s\0%s\0' "$wt_path" "$wt_branch" >> "$worktrees_to_remove_file"
                      worktree_report="${worktree_report}  ${wt_path}  (${wt_branch})"$'\n'
                    else
                      dirty_worktrees="${dirty_worktrees}  ${wt_path}  (${wt_branch})"$'\n'
                    fi
                    ;;
                esac
              fi
            fi
            ;;
        esac
      fi
      wt_path=''
      wt_branch=''
      ;;
    'worktree '*)
      wt_path=${field#worktree }
      ;;
    'branch refs/heads/'*)
      wt_branch=${field#branch refs/heads/}
      ;;
  esac
done < <(git worktree list --porcelain -z)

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

if [ -n "$dirty_worktrees" ]; then
  printf 'worktree 保留（有未提交改动，--force 会抹掉它们；先提交或 stash）：\n%s' \
    "$dirty_worktrees"
fi

if [ -n "$remote_skipped" ]; then
  printf '远端保留（%s）：%s\n' "$remote_delete_note" \
    "$(printf '%s' "$remote_skipped" | paste -sd' ' -)"
fi

if [ -n "$remote_candidates" ]; then
  if [ "$mode" = 'apply' ]; then
    remote_header='远端删除（已执行）'
  else
    remote_header='远端删除（--apply 时执行）'
  fi
  printf '%s：\n' "$remote_header"
  while read -r branch remote_sha; do
    [ -n "$branch" ] || continue
    printf '  git push origin --delete -- %s\n' "$branch"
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
remote_failed=''

# 删除顺序：worktree → 远端 → 本地。
# 远端放在本地之前是有意的：`git push --delete` 是唯一会因网络/权限/保护规则失败的一步。
# 若先删本地，远端失败就会留下「本地没了、远端还在」——虽然可从远端取回，但状态与用户
# 预期相反。反过来（远端已删、本地删除失败）本地分支还在，更接近「什么都没发生」。
if [ -s "$worktrees_to_remove_file" ]; then
  while IFS= read -r -d '' wt_path && IFS= read -r -d '' wt_branch; do
    [ -n "$wt_path" ] || continue
    if git worktree remove --force "$wt_path"; then
      printf 'worktree 已移除：%s (%s)\n' "$wt_path" "$wt_branch"
    else
      printf 'WARN: worktree 移除失败：%s\n' "$wt_path" >&2
      failures=$((failures + 1))
    fi
  done < "$worktrees_to_remove_file"
fi

if [ -n "$remote_candidates" ]; then
  while read -r branch remote_sha; do
    [ -n "$branch" ] || continue
    case "$branch" in
      main | dev | HEAD) continue ;;
    esac
    # `--force-with-lease` 钉住 fetch 时观测到的 SHA：fetch 与这一步之间别人推上来的
    # 提交会让 lease 失配、git 拒绝删除，而不是把它们一起删掉（TOCTOU）。
    if git push --quiet origin --delete \
      --force-with-lease="refs/heads/${branch}:${remote_sha}" -- "$branch"; then
      # push --delete 通常会顺手删掉本地 remote-tracking 引用；--no-fetch 或老版本 git 下
      # 不一定，显式清一次让「远端分支已消失」在本地引用上也成立。
      git update-ref -d "refs/remotes/origin/${branch}" 2> /dev/null || true
      printf '远端分支已删除：origin/%s\n' "$branch"
    else
      printf 'WARN: 远端分支删除失败：origin/%s（本地分支保留）\n' "$branch" >&2
      # 远端没删掉就不动本地：留下可自洽的状态，下次重跑会再试一次。
      remote_failed="${remote_failed}${branch}"$'\n'
      failures=$((failures + 1))
    fi
  done <<< "$remote_candidates"
fi

if [ -n "$local_candidates" ]; then
  while IFS= read -r branch; do
    [ -n "$branch" ] || continue
    # 硬编码白名单：与统计阶段同一份，重复写死是有意的（事故就出在删除循环漏了这一层）。
    case "$branch" in
      main | dev | HEAD) continue ;;
    esac
    # 远端删除失败的分支：本地留着，让状态可自洽、下次重跑会再试。
    if [ -n "$remote_failed" ] && printf '%s' "$remote_failed" | grep -qx "$branch"; then
      printf '本地分支保留（远端删除失败）：%s\n' "$branch"
      continue
    fi
    # worktree 还占着这个分支就别删：`git branch -D` 本来也会拒绝，而 dirty worktree
    # 之所以被保留正是因为有未提交改动——分支引用是那摊 WIP 的唯一归属线索。
    if git worktree list --porcelain -z | tr '\0' '\n' | grep -qxF -- "branch refs/heads/${branch}"; then
      printf '本地分支保留（仍有 worktree 占用）：%s\n' "$branch"
      continue
    fi
    if git branch -D -- "$branch"; then
      printf '本地分支已删除：%s\n' "$branch"
    else
      printf 'WARN: 本地分支删除失败：%s\n' "$branch" >&2
      failures=$((failures + 1))
    fi
  done <<< "$local_candidates"
fi

if [ "$failures" -gt 0 ]; then
  printf 'ERROR: %d 处删除失败，按上面的 WARN 处理\n' "$failures" >&2
  exit 1
fi
