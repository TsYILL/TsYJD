#!/data/data/com.termux/files/usr/bin/bash
# Termux 一键部署：001 优选 IP 测速在手机上定时自动跑，完全不依赖电脑。
#
# 手机上只需执行这一条命令（脚本必须从文件运行，不能 curl | bash，否则无法交互输入令牌）：
#   curl -fsSL -o ~/cfip_setup.sh https://raw.githubusercontent.com/TsYILL/TsYJD/refs/heads/main/scripts/setup_termux_all.sh && bash ~/cfip_setup.sh
#
# 一条命令内完成：装依赖 → 拉测速脚本 → 配置令牌 → 首次测速提交 → 写定时任务 → 唤醒锁。
# 可重复运行：已装依赖/已有令牌会自动跳过，crontab 去重不会重复添加。
set -e

BASE="https://raw.githubusercontent.com/TsYILL/TsYJD/refs/heads/main"
PY="$HOME/cfip_bench_mobile.py"
TOKEN="$HOME/.cfip/token"
LOG="$HOME/cfip.log"

echo "=== 1/6 换国内镜像源 + 安装依赖 ==="
if command -v pkg >/dev/null 2>&1; then
  # 官方源 packages.termux.dev 在国内常卡在 2%，幂等替换为清华 TUNA 镜像
  for f in $(find "$PREFIX/etc/apt" -type f \( -name '*.list' -o -name 'sources.list' \) 2>/dev/null); do
    sed -i \
      -e 's@https://packages.termux.dev@https://mirrors.tuna.tsinghua.edu.cn/termux@g' \
      -e 's@https://packages.termux.org@https://mirrors.tuna.tsinghua.edu.cn/termux@g' \
      -e 's@https://termux.net@https://mirrors.tuna.tsinghua.edu.cn/termux@g' "$f" 2>/dev/null || true
  done
  grep -rh '^deb ' "$PREFIX/etc/apt" 2>/dev/null | head -5 || true
  pkg update -y
  pkg install -y curl python cronie
else
  echo "未检测到 pkg（非 Termux 环境），跳过安装，要求已有 python/curl"
fi
python --version

echo "=== 2/6 下载测速脚本 ==="
curl -fsSL -o "$PY" "$BASE/scripts/cfip_bench_mobile.py"
python -c "import sys; compile(open(sys.argv[1], encoding='utf-8').read(), sys.argv[1], 'exec')" "$PY"
chmod +x "$PY"
echo "已装到 $PY（语法校验通过）"

echo "=== 3/6 配置 GitHub 令牌 ==="
mkdir -p "$HOME/.cfip"
if [ -s "$TOKEN" ]; then
  echo "已有 $TOKEN，跳过输入（要换令牌就删掉它再跑）"
elif [ -n "$GITHUB_PAT_001" ]; then
  printf '%s' "$GITHUB_PAT_001" > "$TOKEN"
  echo "已从环境变量 GITHUB_PAT_001 写入"
else
  echo "请粘贴对该仓库有 Contents: Read and write 权限的 fine-grained PAT"
  echo "（就是之前生成过的那条 github_pat_ 开头的令牌；输入不显示）"
  read -rs -p "GitHub PAT: " TOK
  echo
  if [ -z "$TOK" ]; then echo "令牌为空，已取消"; exit 1; fi
  printf '%s' "$TOK" > "$TOKEN"
  unset TOK
fi
chmod 600 "$TOKEN"
echo "令牌已就绪（权限 600，勿同步云盘/截图）"

echo "=== 4/6 首次测速并提交（约 1 分钟）==="
python "$PY"

echo "=== 5/6 设定定时任务（每 6 小时整点）==="
if command -v crontab >/dev/null 2>&1; then
  CRON_LINE="0 */6 * * * cd $HOME && python cfip_bench_mobile.py >> $LOG 2>&1"
  ( crontab -l 2>/dev/null | grep -v 'cfip_bench_mobile.py' ; echo "$CRON_LINE" ) | crontab -
  crontab -l
  if command -v crond >/dev/null 2>&1; then
    pkill crond 2>/dev/null || true
    crond
    echo "crond 已启动"
  fi
else
  echo "未检测到 crontab，跳过定时（请确认已装 cronie）"
fi

echo "=== 6/6 保持后台不被杀 ==="
if command -v termux-wake-lock >/dev/null 2>&1; then
  termux-wake-lock
  echo "已获取唤醒锁"
else
  echo "建议安装 Termux:API，再 pkg install termux-api && termux-wake-lock，"
  echo "     可避免手机休眠后定时任务被系统冻结；另在系统设置里关掉 Termux 的电池优化。"
fi

echo
echo "完成。之后每 6 小时自动更新 https://raw.githubusercontent.com/TsYILL/TsYJD/refs/heads/main/001"
echo "查看日志：tail -f $LOG"
echo "立即再跑：python $PY"
echo "改频率：crontab -e（编辑那行 0 */6 * * *）后执行 pkill crond; crond"
echo "换令牌：rm $TOKEN 后重新运行本脚本"
echo "注意：Termux 被系统彻底杀掉后 crond 不会自启；开机自启需 Termux:Boot 把 'crond' 放进 ~/.termux/boot/。"
