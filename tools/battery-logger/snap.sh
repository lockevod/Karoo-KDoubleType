# One reading of the CPU time of every process since it started: 0.1 s of CPU. `karoo_battery.py cpu` and ab.sh use it.
read u _ < /proc/uptime
echo "T $u $(cat /sys/class/kgsl/kgsl-3d0/gpubusy)"
head -1 /proc/stat
cat /proc/[0-9]*/stat 2>/dev/null
ps -A -o PID,NAME | sed 's/^ */N /'
