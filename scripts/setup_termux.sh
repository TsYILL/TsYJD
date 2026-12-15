#!/data/data/com.termux/files/usr/bin/bash
# Termux 一键部署：让 001 优选 IP 测速在手机上定时自动跑，完全不依赖电脑。
# 用法：把 cfip_bench_mobile.py 与 setup_termux.sh 放在同一目录，然后
#   bash setup_termux.sh
# 之后每 6 小时自动跑一次并更新 GitHub TsYILL/TsYJD 的 001 文件。
set -e

echo "=== 1/5 安装依赖 ==="
pkg install -y python cronie

echo "=== 2/5 安装脚本 ==="
cp "$(dirname "$0")/cfip_bench_mobile.py" "$HOME/cfip_bench_mobile.py"
chmod +x "$HOME/cfip_bench_mobile.py"
echo "已放到 $HOME/cfip_bench_mobile.py"

echo "=== 3/5 令牌检查 ==="
mkdir -p "$HOME/.cfip"
if [ ! -s "$HOME/.cfip/token" ]; then
  echo "首次需要配置令牌：请手动运行一次"
  echo "    python $HOME/cfip_bench_mobile.py"
  echo "按提示粘贴 fine-grained PAT（Contents: Read and write），会自动存到 ~/.cfip/token。"
  echo "存好后重新运行 bash setup_termux.sh 继续。"
  exit 0
fi
chmod 600 "$HOME/.cfip/token"
echo "令牌已就绪：$HOME/.cfip/token"

echo "=== 4/5 设定定时任务（每 6 小时整点）==="
CRON_LINE="0 */6 * * * cd $HOME && python cfip_bench_mobile.py >> $HOME/cfip.log 2>&1"
( crontab -l 2>/dev/null | grep -v 'cfip_bench_mobile.py' ; echo "$CRON_LINE" ) | crontab -
echo "crontab："
crontab -l
pkill crond 2>/dev/null || true
crond
echo "crond 已启动"

echo "=== 5/5 保持后台不被杀 ==="
if command -v termux-wake-lock >/dev/null 2>&1; then
  termux-wake-lock
  echo "已获取唤醒锁"
else
  echo "提示：安装 Termux:API（同一发行渠道）并 pkg install termux-api，"
  echo "     再执行 termux-wake-lock，可避免手机休眠后定时任务被系统冻结。"
fi

echo
echo "完成。查看日志：tail -f $HOME/cfip.log"
echo "立即手动跑一次：python $HOME/cfip_bench_mobile.py"
echo "改频率：crontab -e（编辑那行 0 */6 * * *）后执行 pkill crond; crond"
echo
echo "注意：Termux 被系统彻底杀掉后 crond 不会自动重启；"
echo "      需要开机自启可再装 Termux:Boot，把 'crond' 放进 ~/.termux/boot/。"
