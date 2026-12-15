#!/data/data/com.termux/files/usr/bin/bash
# Termux 交互式分段部署：一条命令启动，每段跑完暂停等回车，便于查看结果/定位问题。
# 手机端执行（必须从文件运行，不能 curl | bash）：
#   curl -fsSL -o ~/cfip_steps.sh https://raw.githubusercontent.com/TsYILL/TsYJD/refs/heads/main/scripts/setup_termux_steps.sh && bash ~/cfip_steps.sh
# 任一段失败会自动停下；修好后重新 bash ~/cfip_steps.sh，前面各段幂等可重跑。
set -e

BASE="https://raw.githubusercontent.com/TsYILL/TsYJD/refs/heads/main"
PY="$HOME/cfip_bench_mobile.py"
LOG="$HOME/cfip.log"

step() { echo; echo "===== $1 ====="; }
next() { echo; read -r -p "[回车] 继续下一段（Ctrl+C 中止） " _ || true; }

step "1/8 换国内镜像源 + 更新索引"
for f in $(find "$PREFIX/etc/apt" -type f \( -name '*.list' -o -name 'sources.list' \) 2>/dev/null); do
  sed -i \
    -e 's@https://packages.termux.dev@https://mirrors.tuna.tsinghua.edu.cn/termux@g' \
    -e 's@https://packages.termux.org@https://mirrors.tuna.tsinghua.edu.cn/termux@g' \
    -e 's@https://termux.net@https://mirrors.tuna.tsinghua.edu.cn/termux@g' "$f" 2>/dev/null || true
done
grep -rh '^deb ' "$PREFIX/etc/apt" 2>/dev/null || true
apt clean
pkg update -y
echo "通过：deb 指向 mirrors.tuna.tsinghua.edu.cn，pkg update 无报错"
next

step "2/8 安装依赖"
pkg install -y curl python cronie
python --version
echo "通过：显示 Python 3.x"
next

step "3/8 下载测速脚本"
curl -fsSL -o "$PY" "$BASE/scripts/cfip_bench_mobile.py"
python -c "import sys;compile(open(sys.argv[1],encoding='utf-8').read(),sys.argv[1],'exec')" "$PY"
wc -l "$PY"
echo "通过：466 行，无语法报错"
next

step "4/8 配置令牌 + 试跑（不提交）"
echo "出现 'GitHub PAT (Contents: Read and write): ' 时粘贴令牌（输入不显示，回车）"
echo "若没提示输入，说明 ~/.cfip/token 已存在，无需处理"
python "$PY" --dry-run
echo "通过：末尾出现 dry-run N lines (not submitted)"
next

step "5/8 正式跑并更新 001"
python "$PY"
echo "通过：updated <commit> 或 unchanged"
next

step "6/8 定时任务（每 6 小时整点）"
( crontab -l 2>/dev/null | grep -v 'cfip_bench_mobile.py' ; echo "0 */6 * * * cd $HOME && python cfip_bench_mobile.py >> $LOG 2>&1" ) | crontab -
crontab -l
pkill crond 2>/dev/null || true
crond
echo "通过：crontab -l 打印出 0 */6 * * * 那行"
next

step "7/8 保活"
pkg install -y termux-api
if termux-wake-lock; then
  echo "已获取唤醒锁"
else
  echo "termux-wake-lock 失败：请下拉展开 Termux 通知，点 ACQUIRE WAKELOCK"
fi
mkdir -p "$HOME/.termux/boot" && echo 'crond' > "$HOME/.termux/boot/crond"
echo "通过：唤醒锁就绪（或通知里已点 ACQUIRE WAKELOCK）"
next

step "8/8 验收"
tail -n 30 "$LOG" 2>/dev/null || echo "（暂无日志，定时任务尚未触发）"
echo
echo "结果：https://raw.githubusercontent.com/TsYILL/TsYJD/refs/heads/main/001"
echo "完成。"
