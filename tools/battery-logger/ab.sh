# Runs on the Karoo, started by `karoo_battery.py ab`: ab.sh ROUNDS SECONDS NEED_BATTERY package...
# Compares the whole Karoo with and without each extension. Writes to data.csv, every 5 s:
#   uptime,package,round,on,secondsInPhase,microAmpsHex,milliVolts,level,awake,plugged,running
# and to cpu.txt two readings of the CPU per phase (snap.sh), after "P package round on".
# The Karoo's app store hosts the extensions. It retries a dead one once, 5 s later, and never again, so a package disabled
# for 8 s and enabled again stays stopped; a reboot at any later moment brings it back. Installing the same APK over itself
# (data kept) makes the store start it. Restarting the store would too, but it restarts every extension: RideReplay stops
# feeding data and KSafe announces a new ride.
# The ride app does not ask a returned extension for its fields again, so it is restarted in every phase, with and without
# the extension: the recording goes on in another process.
D=/data/local/tmp/ab; SETTLE=60; ASLEEP="the Karoo went to sleep"; R=$1; S=$2; NEED=$3; shift 3
echo "$@" > $D/pkgs; echo $$ > $D/pid; echo starting > $D/state
up() { read u _ < /proc/uptime; echo ${u%%.*}; }   # not the clock: RideReplay moves it
enable() { # marker kept until the package is really enabled
  [ -f $D/off ] || return 0
  for i in 1 2 3 4 5; do
    pm default-state --user 0 "$(cat $D/off)" >/dev/null 2>&1 && { rm -f $D/off; return 0; }
    sleep 3
  done
  return 1
}
wake() { # package; also puts back its compiled code, which an install drops
  [ -n "$(pidof "$1")" ] && return 0
  pm install -r $(cat $D/$1.by) $D/$1.apk >/dev/null 2>&1 && cmd package compile -m "$(cat $D/$1.opt)" -f "$1" >/dev/null 2>&1
  for i in 1 2 3 4 5 6 7 8 9 10; do [ -n "$(pidof "$1")" ] && return 0; sleep 1; done
  return 1
}
ride() { # start the ride app again on the ride screen
  am force-stop io.hammerhead.rideapp; sleep 2
  am start -n io.hammerhead.rideapp/.views.ride.RideActivity >/dev/null 2>&1
}
onride() { case "$(dumpsys activity activities | grep topResumed)" in *rideapp*RideActivity*) return 0 ;; esac; return 1; }
cpu() { echo "P $1 $2 $3" >> $D/cpu.txt; sh $D/snap.sh >> $D/cpu.txt; }
finish() {
  trap '' INT TERM HUP
  ok=1; enable || ok=0
  for q in $(cat $D/pkgs); do wake $q || ok=0; done
  # not after a sleep: it may be awake again for a real ride
  [ -f $D/started ] && [ "$1" != "$ASLEEP" ] && ride
  if [ $ok = 1 ]; then rm -f $D/pid; echo "$1" > $D/state; else echo "$1, NOT RESTORED" > $D/state; fi
  exit
}
trap 'finish stopped' INT TERM HUP
look() { # sets pl (plugged) and aw (screen on)
  b=$(dumpsys battery); case "$b" in *"powered: true"*) pl=1 ;; *) pl=0 ;; esac
  aw=$(dumpsys power | grep -c 'mWakefulness=Awake')
}
beat() { # never carry on by itself into another moment, such as a real ride the day after
  now=$(up); [ $((now - prev)) -gt 30 ] && finish "$ASLEEP"; prev=$now
}
phase() { # package round on
  beat; : > $D/started
  # stopped in every phase, so both states pay the same
  echo "$1" > $D/off; sync
  pm disable-user --user 0 "$1" >/dev/null 2>&1; sleep 8
  enable || finish "could not enable $1"
  if [ "$3" = 1 ]; then beat; wake "$1" || finish "could not start $1"; prev=$(up); fi
  beat; ride; beat; t0=$now; t=0; first=1
  while [ $t -lt $S ]; do
    sleep 5
    beat; t=$((now - t0)); look
    lv=$(echo "$b" | sed -n 's/^  level: //p'); mv=$(echo "$b" | sed -n 's/^  voltage: //p')
    c=$(service call batteryproperties 1 i32 2 | tr -d '\n' | sed 's/.*00000001 \([0-9a-f]\{8\}\).*/\1/')
    echo "$now,$1,$2,$3,$t,$c,$mv,$lv,$aw,$pl,$([ -n "$(pidof "$1")" ] && echo 1 || echo 0)" >> $D/data.csv
    [ $first = 1 ] && [ $t -ge $SETTLE ] && { first=0; onride || finish "the ride screen is gone"; cpu $1 $2 $3; }
    [ $pl = $NEED ] && finish "$([ $pl = 1 ] && echo plugged in || echo unplugged)"
    [ $aw = 0 ] && finish "screen off"
    [ -n "$lv" ] && [ "$lv" -lt 15 ] && finish "battery low"
  done
  onride || finish "the ride screen is gone"
  cpu $1 $2 $3
}
for q in "$@"; do
  a=$(pm path $q | sed 's/package://'); [ -f "$a" ] || finish "$q: not a single APK"
  cp "$a" $D/$q.apk
  b=$(dumpsys package $q | sed -n 's/.*installerPackageName=//p' | head -1); case "$b" in ""|null) b= ;; *) b="-i $b" ;; esac; echo "$b" > $D/$q.by
  b=$(dumpsys package dexopt | grep -A3 "\[$q\]" | sed -n 's/.*\[status=\([a-z-]*\)\].*/\1/p' | head -1); echo ${b:-verify} > $D/$q.opt
done
echo waiting > $D/state
prev=$(up); end=$((prev + 1200)); look
while [ "$NEED" = 1 ] && { [ $pl = 1 ] || [ $aw = 0 ]; }; do
  sleep 5; beat; [ $now -gt $end ] && finish "not unplugged in 20 min"; look
done
echo running > $D/state
for p in "$@"; do
  r=1
  while [ $r -le "$R" ]; do # on-off, off-on, ...: with an even number of rounds a slow drift cancels out
    a=$((r % 2)); phase "$p" $r $a; phase "$p" $r $((1 - a)); r=$((r + 1))
  done
done
finish done
