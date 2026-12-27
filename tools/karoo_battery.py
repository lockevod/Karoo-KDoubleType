#!/usr/bin/env python3
"""Battery use of a Karoo, from the computer (adb + fitdecode). Read-only on the device; data stays in ~/karoo-battery.

  karoo_battery.py cpu [min]  what every app uses right now, live (3 min by default). Works on the cable. Compares with the last time.
  karoo_battery.py ab X... what the Karoo saves without each extension X: its own CPU and what it makes the others work.
                           On the cable, with a simulated ride on screen; 40 min per extension, never on a real ride (it
                           stops KSafe too). `ab bateria X...` waits for the cable to be pulled and measures mA as well.
  karoo_battery.py ab-end  stops it, turns everything on again and shows the result.
  karoo_battery.py apps    CPU per app and crashes since the last full charge. Run it when back from a ride.
  karoo_battery.py log     mA and share of every extension, from the logger app (battery-logger/install.sh).
  karoo_battery.py rides   battery %/h of every ride: the Karoo writes its level into the FIT.

Why CPU time and not Android's mAh: the Karoo's power profile explains only ~6 % of the real drain. The CPU of /proc was
checked against a perfetto trace of the same minute (2026-12-26): within 4 % for every app above 1 % of a core.
"""
import datetime as dt, json, pathlib, random, re, subprocess, sys, tarfile, warnings
from concurrent.futures import ProcessPoolExecutor

HOME = pathlib.Path.home() / "karoo-battery"
LOGS = "/sdcard/Android/data/com.enderthor.batterylogger/files"


def adb(cmd, text=True):
    return subprocess.run(["adb", "exec-out", cmd], capture_output=True, text=text, check=True).stdout


def packages():
    """({uid: name}, [uids of Karoo extensions, whoever wrote them], {extension: versionCode})"""
    exts = set(re.findall(r"^\s*([\w.]+)/", adb("cmd package query-services --brief -a io.hammerhead.karooext.KAROO_EXTENSION"), re.M))
    uids, versions = {}, {}
    for name, ver, uid in re.findall(r"package:(\S+) versionCode:(\d+) uid:(\d+)", adb("pm list packages -U --show-versioncode")):
        uids.setdefault(uid, []).append(name)
        if name in exts:
            versions[name] = ver
    names = {u: sorted(n, key=lambda x: x not in exts)[0] + (f" +{len(n) - 1}" if len(n) > 1 else "") for u, n in uids.items()}
    return names, [u for u, n in uids.items() if exts & set(n)], versions


def parse_stats(raw):
    """(hours on battery, screen-on hours, % discharged, {uid: cpu seconds}) of a `batterystats -c --charged` dump."""
    hours = screen = drop = 0
    cpu = {}
    for p in (l.split(",") for l in raw.splitlines()):
        if len(p) < 6 or p[2] != "l":
            continue
        if p[3] == "bt":
            hours = int(p[5]) / 3.6e6
        elif p[3] == "m":
            screen = int(p[4]) / 3.6e6
        elif p[3] == "dc":
            drop = int(p[5])  # upper bound
        elif p[3] == "cpu":
            cpu[p[1]] = cpu.get(p[1], 0) + (int(p[4]) + int(p[5])) / 1000
    return hours, screen, drop, cpu


def apps():
    hours, screen, drop, cpu = parse_stats(adb("dumpsys batterystats -c --charged"))
    if hours < 0.1:
        sys.exit("Menos de 6 minutos con batería desde la última carga: no hay nada que medir.")
    names, exts, versions = packages()
    total = sum(cpu.values())
    rows = [dict(app=names.get(u, f"uid {u}"), ext=u in exts, cpu_s=round(s)) for u, s in sorted(cpu.items(), key=lambda x: -x[1])]
    out = dict(date=dt.datetime.now().isoformat(timespec="minutes"), firmware=adb("getprop ro.build.version.incremental").strip(),
               hours=round(hours, 2), screen_h=round(screen, 2), drop=drop, apps=rows,
               versions=versions)
    HOME.mkdir(exist_ok=True)
    (HOME / f"apps-{out['date'].replace(':', '')}.json").write_text(json.dumps(out, indent=1))
    print(f"{hours:.1f} h con batería ({screen:.1f} h con pantalla), -{drop} % = {drop / hours:.1f} %/h   firmware {out['firmware']}")
    print(f"{'':42}{'CPU s':>7}{'% núcleo':>10}{'% total':>9}")
    ext = 0
    for i, r in enumerate(rows):
        mine = r["ext"]
        ext += r["cpu_s"] * mine
        if i < 10 or mine:
            print(f"{'* ' if mine else '  '}{r['app']:40}{r['cpu_s']:7}{r['cpu_s'] / hours / 36:9.1f}%{100 * r['cpu_s'] / total:8.1f}%")
    print(f"  {'TODAS LAS EXTENSIONES (*)':40}{ext:7}{ext / hours / 36:9.1f}%{100 * ext / total:8.1f}%")
    since = (dt.datetime.now() - dt.timedelta(days=7)).isoformat(" ")
    for name in sorted(versions):
        info = adb(f"dumpsys activity exit-info {name}")
        bad = [t for t, r in re.findall(r"timestamp=(\S+ \S+).*?reason=\d+ \(([^\n]*)\)", info, re.S) if ("CRASH" in r or "ANR" in r) and t > since]
        if bad:
            print(f"! {name}: {len(bad)} caídas en 7 días, la última {bad[0][:16]}")


TOOLS = pathlib.Path(__file__).parent / "battery-logger"
BLOCKS = 8


def parse_snaps(raw):
    """Readings of snap.sh: [dict(t, gpu 0..1, busy, idle (s), cpu={pid: s}, names={pid: name}, tag=words after "P")]."""
    out, tag = [], []
    for l in raw.splitlines():
        if l.startswith("P "):
            tag = l.split()[1:]
        elif l.startswith("T "):
            t, busy, total = map(float, l.split()[1:4])
            out.append(dict(t=t, gpu=busy / total if total else 0, cpu={}, names={}, tag=tag))
        elif l.startswith("cpu "):
            c = [int(x) / 100 for x in l.split()[1:9]]
            out[-1]["busy"] = sum(c) - c[3] - c[4]
        elif l.startswith("N "):
            _, pid, name = l.split(None, 2)
            if pid != "PID":
                out[-1]["names"][pid] = name
        elif m := re.match(r"(\d+) \(.*\) \S (.*)", l):
            f = m[2].split()
            out[-1]["cpu"][m[1]] = (int(f[10]) + int(f[11])) / 100
    return out


def used(a, b):
    """{process name: % of a core} between two readings, and "TOTAL" of the Karoo. What a process burned before it died is
    only in TOTAL; kernel threads go together."""
    d, out = b["t"] - a["t"], {}
    for pid, s in b["cpu"].items():
        name = b["names"].get(pid) or a["names"].get(pid, "?")
        name = "kernel" if name.startswith("[") else name
        out[name] = out.get(name, 0) + 100 * (s - a["cpu"].get(pid, 0)) / d
    return out | {"TOTAL": 100 * (b["busy"] - a["busy"]) / d}


def uncompiled(exts):
    """Extensions that Android has not compiled, as after an install: their code starts interpreted and uses more CPU."""
    found = re.findall(r"^\s*\[([\w.]+)\]\n(?:\s+path:.*\n)?\s+\w+: \[status=([\w-]+)\]", adb("dumpsys package dexopt"), re.M)
    return {n for n, status in found if n in exts and not status.startswith("speed")}


def cpu(minutes="3"):
    step = round(float(minutes) * 60 / BLOCKS)
    if step < 10:
        sys.exit("Mínimo 1,5 minutos.")
    if adb(f"ls {AB}/pid 2>/dev/null; true").strip():
        sys.exit("Hay una prueba ab en marcha o sin recoger: usa ab-end.")
    look = "dumpsys activity activities | grep topResumed | sed 's/.*u0 //;s/ .*//'; dumpsys battery | grep -c 'powered: true'; "
    before = adb(look).split()
    subprocess.run(["adb", "push", str(TOOLS / "snap.sh"), "/data/local/tmp/snap.sh"], capture_output=True, check=True)
    print(f"Midiendo {float(minutes):g} min. No toques el Karoo.")
    snaps = parse_snaps(adb(f"for i in $(seq {BLOCKS}); do sh /data/local/tmp/snap.sh; sleep {step}; done; sh /data/local/tmp/snap.sh; rm /data/local/tmp/snap.sh"))
    after, exts = adb(look).split(), packages()[2]
    blocks = [used(a, b) for a, b in zip(snaps, snaps[1:])]
    rows = {n: [b.get(n, 0) for b in blocks] for n in {n for b in blocks for n in b}}
    mean = {n: sum(v) / len(v) for n, v in rows.items()}
    # not a process of the extension: its package plus ":something"
    is_ext = {n: n.split(":")[0] in exts for n in rows}
    ok = before == after and "RideActivity" in before[0]
    old = [o for f in sorted(HOME.glob("cpu-*.json")) if (o := json.loads(f.read_text())).get("ok", True) and o["front"] == before[0]]
    old = old[-1] if old else dict(cpu={}, date="")
    out = dict(date=dt.datetime.now().isoformat(timespec="seconds"), front=before[0], ok=ok, cpu={n: round(v, 2) for n, v in mean.items()},
               margin={n: round(margin(v), 2) for n, v in rows.items()}, versions=exts)
    HOME.mkdir(exist_ok=True)
    (HOME / f"cpu-{out['date'].replace(':', '')}.json").write_text(json.dumps(out, indent=1))
    print(f"En pantalla: {before[0]}   GPU al {100 * sum(s['gpu'] for s in snaps) / len(snaps):.0f} %")
    if before != after:
        print("! La pantalla o el cable han cambiado mientras medía: repítelo.")
    if "RideActivity" not in before[0]:
        print("! No está la pantalla de ruta: las extensiones casi no trabajan y esto no dice lo que gastan rodando.")
    if "process-tracker" in rows:
        print("! Android Studio está conectado al Karoo y gasta CPU en él (process-tracker): ciérralo para medir.")
    missing = [e for e in exts if e not in rows]
    if missing:
        print("! Instaladas pero sin funcionar: " + ", ".join(sorted(missing)))
    slow = uncompiled(exts)
    if slow:
        print("! Android no ha compilado estas (pasa tras instalarlas) y gastan de más: " + ", ".join(sorted(n.split(".")[-1] for n in slow))
              + ".\n  Para compararlas en igualdad: adb shell cmd package compile -m speed-profile -f PAQUETE, y reinicia el Karoo.")
    print(f"{'':42}{'% núcleo':>9}{'±':>6}{'antes':>8}   (antes = {old['date'][:16] or 'primera vez'})")
    shown = 0
    for n in sorted(rows, key=lambda n: -mean[n]):
        shown += not is_ext[n]
        if shown <= 13 or is_ext[n]:
            print(f"{'* ' if is_ext[n] else '  '}{n[-40:]:40}{mean[n]:8.1f}%{margin(rows[n]):6.1f}" + (f"{old['cpu'][n]:7.1f}%" if n in old["cpu"] else ""))
    print(f"  {'TODAS LAS EXTENSIONES (*)':40}{sum(v for n, v in mean.items() if is_ext[n]):8.1f}%\n"
          "  ± = solo dentro de esta medida. Una app gasta más en sus primeros 5-10 min: mide después, y repite para fiarte de diferencias pequeñas.\n"
          "  * = extensión, solo su propio proceso. Lo que hace trabajar a los demás (la app de ruta la dibuja, appstore le lleva los datos) lo mide ab.")


def parse_log(raw):
    """Minutes on battery between two CPU readings: [dict(h, mA, mW, screen 0..1, light, cpu={uid: cores})]."""
    out, prev, cur = [], None, []
    for p in (l.split(",") for l in raw.splitlines()):
        try:
            if p[0] == "S" and len(p) == 10:
                mA = abs(int(p[3])) / 1000
                if mA < 5000:  # the Karoo answers MIN_VALUE when it has no reading
                    cur.append((mA, mA * int(p[4]) / 1000, int(p[8]), int(p[9]), int(p[7])))
            elif p[0] == "C" and len(p) > 4:
                t, cpu = int(p[2]), {u: int(ms) for u, ms in (x.split(":") for x in p[4:])}
                if prev and cur and not any(c[4] for c in cur) and 30_000 < t - prev[0] < 90_000:
                    used = {u: (ms - prev[1].get(u, 0)) / (t - prev[0]) for u, ms in cpu.items()}
                    # negative: statistics reset. Different uids: a dump cut short, or an app without a previous count.
                    if min(used.values()) >= 0 and prev[1].keys() == cpu.keys():
                        mA, mW, screen, light = (sum(c[k] for c in cur) / len(cur) for k in range(4))
                        out.append(dict(h=(t - prev[0]) / 3.6e6, mA=mA, mW=mW, screen=screen, light=light, cpu=used))
                prev, cur = (t, cpu), []
        except ValueError:  # line cut by a power off
            prev, cur = None, []
    return out


def discharge(raw):
    """(mAh, % lost) of the unbroken stretch on battery that lost most; a gap would lose % without counting its mAh."""
    best, run, last = (0, 0), 0, None
    for p in (l.split(",") for l in raw.splitlines() if l.startswith("S,")):
        try:
            t, mA, level, plugged = int(p[2]), abs(int(p[3])) / 1000, int(p[6]), int(p[7])
        except (ValueError, IndexError):
            continue
        if plugged or mA >= 5000:
            last = None
            continue
        if last and 0 < t - last[0] < 30_000:
            run += (mA + last[1]) / 2 * (t - last[0]) / 3.6e6
        else:
            run, start = 0, level
        last = (t, mA)
        best = max(best, (run, start - level), key=lambda b: b[1])
    return best


def fit_line(xy):
    """(intercept, slope) of a least-squares line."""
    n = len(xy)
    mx, my = sum(x for x, _ in xy) / n, sum(y for _, y in xy) / n
    sxx = sum((x - mx) ** 2 for x, _ in xy)
    slope = sum((x - mx) * (y - my) for x, y in xy) / sxx if sxx > 1e-9 else 0
    return my - slope * mx, slope


def core_cost(mins):
    """(mW without CPU, mW per core), at equal backlight: power and CPU are both stripped of what the backlight explains."""
    x, y, z = [sum(m["cpu"].values()) for m in mins], [m["mW"] for m in mins], [m["light"] for m in mins]
    ax, bx = fit_line(list(zip(z, x)))
    ay, by = fit_line(list(zip(z, y)))
    slope = fit_line([(xi - ax - bx * zi, yi - ay - by * zi) for xi, yi, zi in zip(x, y, z)])[1]
    return (sum(y) - slope * sum(x)) / len(mins), slope


def core_cost_range(mins):
    """5-95 % range of mW per core, resampling 10-minute blocks; None if the data cannot tell it from zero."""
    if len(mins) < 60:
        return None
    blocks, rnd = [mins[i:i + 10] for i in range(0, len(mins), 10)], random.Random(1)
    fits = sorted((core_cost(sum(rnd.choices(blocks, k=len(blocks)), [])) for _ in range(400)), key=lambda f: f[1])
    low, high = fits[20][1], fits[379][1]
    return (low, high) if low > 0 and core_cost(mins)[0] > 0 and high < 4 * low else None


def pull_logs():
    folder = HOME / "log"
    folder.mkdir(parents=True, exist_ok=True)
    try:
        adb("true")
        subprocess.run(["adb", "pull", "-a", LOGS + "/.", str(folder)], capture_output=True, check=True)
        names, exts, _ = packages()
        for f in folder.glob("battery-*.csv"):  # keep today's names: a uid can change owner later
            if not f.with_suffix(".json").exists():
                f.with_suffix(".json").write_text(json.dumps(dict(names=names, exts=exts)))
    except (subprocess.CalledProcessError, FileNotFoundError):
        print("No se ha podido leer el Karoo: uso los registros ya copiados.")
    return sorted(folder.glob("battery-*.csv"))


def log():
    seen = False
    for f in pull_logs():
        mins = parse_log(f.read_text())
        if len(mins) < 10:
            continue
        seen = True
        who = json.loads(f.with_suffix(".json").read_text()) if f.with_suffix(".json").exists() else dict(names={}, exts=[])
        hours = sum(m["h"] for m in mins)
        mean = lambda ms, k: sum(m["h"] * m[k] for m in ms) / sum(m["h"] for m in ms)
        on, off = [m for m in mins if m["screen"] > 0.9], [m for m in mins if m["screen"] < 0.1]
        print(f"\n{dt.datetime.fromtimestamp(int(f.stem.split('-')[1]) / 1000):%Y-%m-%d %H:%M}  {hours:.1f} h medidas sin cable, media {mean(mins, 'mA'):.0f} mA"
              + (f"; pantalla encendida {mean(on, 'mA'):.0f} mA" if on else "") + (f"; apagada (sin contar cuando duerme) {mean(off, 'mA'):.0f} mA" if off else ""))
        mAh, drop = discharge(f.read_text())
        if drop >= 15:  # the level moves in steps of 1 %
            print(f"  {mAh:.0f} mAh seguidos para {drop} %: la batería se comporta como una de {mAh / (drop + 1) * 100:.0f} a {mAh / (drop - 1) * 100:.0f} mAh")
        cores = {}
        for m in mins:
            for u, c in m["cpu"].items():
                cores[u] = cores.get(u, 0) + c * m["h"] / hours
        cost = core_cost_range(on)
        volts = mean(mins, "mW") / mean(mins, "mA")
        print(f"{'':42}{'% núcleo':>9}" + (f"{'mA orientativos':>16}" if cost else ""))
        for i, (u, c) in enumerate(sorted(cores.items(), key=lambda x: -x[1])):
            if i < 8 or u in who["exts"]:
                print(f"{'* ' if u in who['exts'] else '  '}{who['names'].get(u, f'uid {u}'):40}{100 * c:8.1f}%"
                      + (f"{f'{c * cost[0] / volts:.1f} - {c * cost[1] / volts:.1f}':>16}" if cost else ""))
        print("  * = extensión. mA = lo que sube el consumo cuando sube la CPU, repartido según la CPU de cada app. No es una medida:\n"
              "  incluye radio o pantalla que suban a la vez, y no lo que la app de Hammerhead gasta en pintar sus campos. Para confirmar, compara con y sin ella."
              if cost else f"  Sin mA por app: estos datos no permiten separarlos ({len(on)} min con pantalla; hacen falta 60 y que la corriente siga a la CPU).")
    if not seen:
        sys.exit("Aún no hay 10 minutos de registro sin cable.")


AB = "/data/local/tmp/ab"


def pick(wanted, exts):
    """The extension each word stands for; stops unless every word has exactly one, all different."""
    found = [[e for e in exts if w.lower() in e.lower()] for w in wanted]
    if not wanted or any(len(f) != 1 for f in found) or len({f[0] for f in found}) != len(found):
        sys.exit("Di qué extensiones, cada una una vez y con un trozo de su nombre que solo tenga ella:\n  " + "\n  ".join(exts))
    return [f[0] for f in found]


def booted():
    if adb("getprop sys.boot_completed").strip() != "1" or "package:android" not in adb("pm list packages android"):
        sys.exit("El Karoo aún está arrancando. Repite el comando en un minuto.")


def ab(*wanted, rounds=6, seconds=180):
    booted()
    battery = wanted[:1] == ("bateria",)
    wanted = wanted[battery:]
    if not battery and adb("dumpsys battery | grep -c 'powered: true'; true").strip() == "0":
        sys.exit("El Karoo no está enchufado. Para medir sin cable: ab bateria ...")
    if not battery and "RideActivity" not in adb("dumpsys activity activities | grep topResumed; true"):
        sys.exit("Deja en pantalla una ruta simulada, grabando y con la reproducción en marcha.")
    if adb(f"ls {AB}/pid {AB}/off {AB}/pkgs 2>/dev/null; true").strip():
        sys.exit("Ya hay una prueba en marcha o sin recoger: usa ab-end.")
    chosen = pick(wanted, sorted(e for e in packages()[2] if "ridereplay" not in e))  # it feeds the test
    adb(f"rm -rf {AB}; mkdir -p {AB}")
    subprocess.run(["adb", "push", str(TOOLS / "ab.sh"), str(TOOLS / "snap.sh"), AB], capture_output=True, check=True)
    # the sleep lets it leave the adb session before that ends
    if not adb(f"setsid nohup sh {AB}/ab.sh {rounds} {seconds} {int(battery)} {' '.join(chosen)} >/dev/null 2>&1 </dev/null & sleep 2; cat {AB}/state 2>/dev/null; true"):
        sys.exit("El programa no ha arrancado en el Karoo.")
    print(f"En marcha: {', '.join(chosen)}. " + ("Empieza al quitar el cable con la pantalla encendida (tienes 20 min) y dura" if battery else "No quites el cable. Dura")
          + f" unos {len(chosen) * rounds * 2 * (seconds + 20) // 60} min.\nSi se apaga la pantalla o {'enchufas' if battery else 'quitas'} el cable, termina y lo deja todo en marcha. "
          "No salgas a rodar mientras dure: cada extensión está parada la mitad del tiempo.\n"
          "Si el Karoo se apaga o se reinicia a medias, una puede quedarse apagada (también KSafe): ejecuta ab-end antes de salir.")


def ab_diffs(raw, settle=60):
    """{package: [mA with it - mA without it, per round]}; the first seconds of a phase are start-up cost."""
    got = {}
    for p in (l.split(",") for l in raw.splitlines()):
        try:
            if len(p) == 11 and int(p[4]) >= settle and p[8] != "0" and p[9] == "0" and p[10] == p[3]:
                uA = int(p[5], 16)
                if not uA:  # no reading
                    continue
                got.setdefault((p[1], int(p[2])), {}).setdefault(p[3], []).append(abs(uA - 2 ** 32 if uA >= 2 ** 31 else uA) / 1000)
        except ValueError:
            continue
    out = {l.split(",")[1]: [] for l in raw.splitlines() if l.count(",") == 10}
    for (pkg, _), v in got.items():
        if min(len(v.get("1", [])), len(v.get("0", []))) >= 5:
            out[pkg].append(sum(v["1"]) / len(v["1"]) - sum(v["0"]) / len(v["0"]))
    return out


def ab_cpu(raw):
    """{package: [(% of a core the Karoo saves without it, its own, {process: the same}), per round]}. A phase only counts if the
    extension was running (or not) as it should in both readings."""
    phases = {}
    for s in parse_snaps(raw):
        phases.setdefault(tuple(s["tag"]), []).append(s)
    alive = lambda s, pkg: any(n.split(":")[0] == pkg for n in s["names"].values())
    got = {k: used(*v) for k, v in phases.items() if len(v) == 2 and all(alive(s, k[0]) == (k[2] == "1") for s in v)}
    out = {}
    for (pkg, r, on), a in got.items():
        b = got.get((pkg, r, "0"))
        if on == "1" and b:
            diff = {n: a.get(n, 0) - b.get(n, 0) for n in a.keys() | b.keys()}
            own = sum(diff.pop(n) for n in list(diff) if n.split(":")[0] == pkg)
            out.setdefault(pkg, []).append((diff.pop("TOTAL"), own, diff))
    return out


def show_cpu(got):
    print("\nCPU, en % de un núcleo. Provocado = lo que hace gastar a los demás. Propio y total salen altos: aquí la extensión acaba de\n"
          "arrancar en cada vuelta. Su coste real = provocado + lo que diga `cpu` de ella cuando lleve 10 min en marcha.")
    print(f"  {'':34}{'provocado':>10}{'±':>6}{'propio':>8}{'total':>7}   dónde")
    for pkg, d in got.items():
        if len(d) < 3:
            print(f"  {pkg:34} solo {len(d)} vueltas válidas: no basta")
            continue
        total, own = [x[0] for x in d], [x[1] for x in d]
        extra = [t - o for t, o in zip(total, own)]
        m, o, e = (sum(x) / len(d) for x in (total, own, extra))
        per = {n: [x[2].get(n, 0) for x in d] for n in {n for x in d for n in x[2]}}
        where = sorted(((sum(v) / len(v), n) for n, v in per.items() if abs(sum(v) / len(v)) > max(0.5, margin(v))), key=lambda x: -abs(x[0]))
        print(f"  {pkg:34}{e:10.1f}{margin(extra):6.1f}{o:8.1f}{m:7.1f}   " + ", ".join(f"{n.split('.')[-1]} {v:+.1f}" for v, n in where[:4])
              + ("" if abs(e) > margin(extra) else "  (provocado no se distingue de cero)"))


def margin(d):
    """Half width of the 95 % interval of the mean (Student's t)."""
    t = {2: 12.7, 3: 4.3, 4: 3.18, 5: 2.78, 6: 2.57, 7: 2.45, 8: 2.36}.get(len(d), 2.31)
    m = sum(d) / len(d)
    return t * (sum((x - m) ** 2 for x in d) / (len(d) - 1) / len(d)) ** 0.5


def stopped(pkgs, wait):
    """The packages still without a process after up to `wait` seconds."""
    return adb(f"for i in $(seq {wait}); do m=; for p in {' '.join(pkgs)}; do [ -n \"$(pidof $p)\" ] || m=\"$m $p\"; done; "
               "[ -z \"$m\" ] && break; sleep 1; done; echo $m").split()


def ab_end():
    booted()
    # The script restores everything when told to stop; wait until it is really gone (a pid can belong to something else by now).
    alive = f"p=$(cat {AB}/pid 2>/dev/null) && grep -q ab.sh /proc/$p/cmdline 2>/dev/null"
    if "ALIVE" in adb(f"{alive} && kill $p; for i in $(seq 60); do {alive} || break; sleep 1; done; {alive} && echo ALIVE; true"):
        sys.exit("El programa sigue cerrándose en el Karoo. Repite ab-end en un minuto.")
    tested = list(dict.fromkeys(adb(f"cat {AB}/pkgs {AB}/off 2>/dev/null; true").split()))
    cut = adb(f"ls {AB}/pid {AB}/off 2>/dev/null; true").strip()  # it died without restoring: killed, or the Karoo was switched off
    if tested and (cut or stopped(tested, 15)):
        for pkg in tested:
            adb(f"pm default-state --user 0 {pkg}")
        for pkg in stopped(tested, 8):  # see ab.sh
            adb(f"pm install -r $(cat {AB}/{pkg}.by) {AB}/{pkg}.apk; cmd package compile -m $(cat {AB}/{pkg}.opt) -f {pkg}; true")
        dead = stopped(tested, 30)
        if dead:
            sys.exit(f"ATENCIÓN: sin arrancar: {', '.join(dead)}. Reinicia el Karoo y repite ab-end.")
        print("Había extensiones sin restaurar. Si hay una ruta abierta, reinicia el Karoo para que vuelvan sus campos.")
    if tested:
        print("Comprobado, en marcha:", ", ".join(tested))
    state, raw, snaps = [adb(f"cat {AB}/{f} 2>/dev/null; true") for f in ("state", "data.csv", "cpu.txt")]
    state, stamp = state.strip(), f"{dt.datetime.now():%Y-%m-%dT%H%M%S}"
    if raw:
        HOME.mkdir(exist_ok=True)
        (HOME / f"ab-{stamp}.csv").write_text(raw)
        (HOME / f"ab-{stamp}-cpu.txt").write_text(snaps)
    adb(f"rm -f {AB}/pid {AB}/off {AB}/pkgs")
    print("Estado:", state.replace(", NOT RESTORED", "") or "sin prueba")
    if snaps:
        show_cpu(ab_cpu(snaps))
    diffs = {p: d for p, d in ab_diffs(raw).items() if d}  # none on the cable: the current there is the charger's
    if diffs:
        print("\nCorriente de la batería")
    for pkg, d in diffs.items():
        if len(d) < 3:
            print(f"  {pkg:36} solo {len(d)} vueltas válidas: no basta")
        else:
            m = sum(d) / len(d)
            print(f"  {pkg:36} {m:6.1f} mA ± {margin(d):.1f}   " + ("" if abs(m) > margin(d) else "(no se distingue de cero)") + f"  {len(d)} vueltas")
    if len(diffs) > 1:
        print("  Con varias extensiones es más fácil que alguna salga alta por azar: repite la que quede cerca de su margen.")


def read_fit(path):
    import fitdecode
    warnings.simplefilter("ignore")
    levels, ses = [], {}
    try:
        with fitdecode.FitReader(str(path), check_crc=fitdecode.CrcCheck.DISABLED) as fit:
            for m in fit:
                if m.frame_type != fitdecode.FIT_FRAME_DATA:
                    continue
                get = lambda k: m.get_value(k, fallback=None)
                if m.name == "device_info" and get("device_index") == "creator" and get("charge") is not None:
                    levels.append((get("timestamp").timestamp(), get("charge")))
                elif m.name == "session":
                    ses = dict(km=(get("total_distance") or 0) / 1000, temp=get("avg_temperature"))
    except Exception as e:  # a damaged FIT must not stop the others
        return dict(error=repr(e)[:80])
    return dict(levels=levels, **ses)


def drain(ride):
    """(start, hours, % per hour), or None if it does not measure a real ride (short, indoors, charging)."""
    lv = ride.get("levels") or []
    if len(lv) < 2 or ride.get("km", 0) < 15 or any(b[1] > a[1] for a, b in zip(lv, lv[1:])):
        return None
    hours = (lv[-1][0] - lv[0][0]) / 3600
    return (lv[0][0], hours, (lv[0][1] - lv[-1][1]) / hours) if 1 <= hours <= 8 else None


def rides():
    fits, cache = HOME / "fits", HOME / "rides.json"
    fits.mkdir(parents=True, exist_ok=True)
    known = json.loads(cache.read_text()) if cache.exists() else {}
    names = re.findall(r"[\w-]+\.fit", adb("cd /sdcard/FitFiles && find . -maxdepth 1 -name '*.fit' -size +60k"))
    new = [n for n in names if n not in known]
    if new:
        tar = HOME / "new.tar"
        tar.write_bytes(adb("cd /sdcard/FitFiles && tar cf - " + " ".join(new), text=False))
        with tarfile.open(tar) as t:
            t.extractall(fits, filter="data")
        tar.unlink()
        with ProcessPoolExecutor() as ex:
            known.update((n, r) for n, r in zip(new, ex.map(read_fit, [fits / n for n in new])) if "error" not in r)
        cache.write_text(json.dumps(known))
    months = {}
    for start, hours, rate, temp in sorted((*d, r.get("temp")) for r in known.values() if (d := drain(r))):
        day = dt.datetime.fromtimestamp(start)
        months.setdefault(f"{day:%Y-%m}", []).append((hours, rate))
        print(f"{day:%Y-%m-%d}  {hours:4.1f} h  {rate:5.1f} %/h  {temp if temp is not None else '?':>3} °C  {'█' * round(rate)}")
    print("\nMedia por mes (ponderada por horas)")
    for m, x in months.items():
        print(f"{m}  {len(x)} salidas  {sum(h * r for h, r in x) / sum(h for h, _ in x):5.1f} %/h")


def selftest():
    raw = "9,0,l,bt,4,7200000,7200000\n9,0,l,m,3600000,0\n9,0,l,dc,25,26\n9,10351,l,cpu,60000,30000,0"
    assert parse_stats(raw) == (2.0, 1.0, 26, {"10351": 90.0})
    assert drain(dict(km=40, levels=[(0, 98), (7200, 78)])) == (0, 2.0, 10.0)
    assert drain(dict(km=40, levels=[(0, 98), (3600, 90), (7200, 95)])) is None  # charging
    assert drain(dict(km=0, levels=[(0, 98), (7200, 78)])) is None  # indoors
    def rows(n, mW):  # uid 7 burns 0..0.9 cores; mW(cores, light) at a falling voltage
        out, total = [], 0
        for i in range(n):
            c, light, mV = ((i * 7) % 10) / 10, (i * 3) % 11, 4300 - 5 * i
            total += int(c * 60000)
            out += [f"S,0,{i * 60000 + 1},{-int(mW(c, light) / mV * 1e6)},{mV},200,90,0,1,{light}", f"C,0,{i * 60000 + 2},9,7:{total}"]
        return out
    good = rows(120, lambda c, light: 800 + 400 * c + 50 * light)
    mins = parse_log("\n".join(good))
    base, slope = core_cost(mins)
    low, high = core_cost_range(mins)
    assert len(mins) == 119 and abs(slope - 400) < 5 and 390 < low <= high < 410 and base > 0, (len(mins), base, slope, low, high)
    noise = random.Random(2)
    assert core_cost_range(parse_log("\n".join(rows(120, lambda c, light: 800 + noise.gauss(0, 200))))) is None  # CPU costs nothing
    assert len(parse_log("\n".join(good[:9] + ["C,0,300000,9,7:12,8:", "C,0,300001,9,7", "S,0,1,,1,1,1,0,1,1"]))) == 3  # cut lines
    assert parse_log("S,0,1,-5,1,1,1,1,1,1\nC,0,2,9,7:1\nS,0,3,-5,1,1,1,1,1,1\nC,0,60002,9,7:9") == []  # plugged in
    assert parse_log("C,0,2,9,7:1,8:5\nS,0,3,-5,1,1,1,0,1,1\nC,0,60002,9,7:9") == []  # uid missing: dump cut short
    assert parse_log("C,0,2,9,7:1\nS,0,3,-5,1,1,1,0,1,1\nC,0,60002,9,7:9,8:240000") == []  # the same, first dump
    steady = lambda t0, lv: [f"S,0,{t0 + i * 10000},-300000,3900,200,{lv - i // 36},0,1,1" for i in range(721)]
    assert [round(x) for x in discharge("\n".join(steady(0, 90)))] == [600, 20]
    assert [round(x) for x in discharge("\n".join(steady(0, 90) + steady(14_400_000, 50)))] == [600, 20]  # asleep in between
    phase = lambda r, on, mA: [f"0,a.b,{r},{on},{t},{2 ** 32 - (mA + (300 if t < 60 else 0)) * 1000:x},3900,80,1,0,{on}" for t in range(5, 121, 5)]
    d = ab_diffs("\n".join(sum([phase(r, 1, 320 + r) + phase(r, 0, 300) for r in (1, 2, 3)], [])))
    assert [round(x) for x in d["a.b"]] == [21, 22, 23] and 2.4 < margin(d["a.b"]) < 2.6, d
    assert ab_diffs("0,a.b,1,1,90,00000000,3900,80,1,0,1") == {"a.b": []}  # 0 = no reading; still listed
    def snap(tag, t, ride, kd):  # pid 9 is the extension; it is only there when on
        rows = [f"P {tag}", f"T {t} 50 100", f"cpu {ride + (kd or 0) + 7} 0 0 {t * 400} 0 0 0 0 0 0", "4 (ride app) S" + " 1" * 10 + f" {ride} 0", "N   PID NAME", "N     4 io.rideapp"]
        return rows + ([f"9 (a) S" + " 1" * 10 + f" {kd} 0", "N     9 a.b"] if kd is not None else [])
    text = "\n".join(sum([snap(f"a.b {r} 1", 0, 0, 0) + snap(f"a.b {r} 1", 100, 4000, 1500 + r) + snap(f"a.b {r} 0", 200, 0, None) + snap(f"a.b {r} 0", 300, 3000, None) for r in (1, 2, 3)], []))
    first = parse_snaps(text)
    assert {n: round(v, 2) for n, v in used(first[0], first[1]).items()} == {"io.rideapp": 40.0, "a.b": 15.01, "TOTAL": 55.01} and first[0]["gpu"] == 0.5, used(first[0], first[1])
    (total, own, rest), *more = ab_cpu(text)["a.b"]
    assert [round(x, 2) for x in (total, own, rest["io.rideapp"])] == [25.01, 15.01, 10] and len(more) == 2
    assert ab_cpu(text.replace("N     9 a.b", "N     9 x")) == {}  # never seen running: not a valid "on" phase
    exts = ["x.kSafe", "x.kpower", "y.power"]
    assert pick(["ksafe", "kpow"], exts) == ["x.kSafe", "x.kpower"]
    for bad in (["power", "zzz"], ["ksafe", "KSAFE"], []):
        try:
            pick(bad, exts)
        except SystemExit:
            continue
        raise AssertionError(bad)
    print("ok")


if __name__ == "__main__":
    cmds = {"cpu": cpu, "apps": apps, "log": log, "ab": ab, "ab-end": ab_end, "rides": rides, "selftest": selftest}
    if len(sys.argv) < 2 or sys.argv[1] not in cmds or (len(sys.argv) > 2 and sys.argv[1] not in ("ab", "cpu")):
        sys.exit(__doc__)
    try:
        cmds[sys.argv[1]](*sys.argv[2:])
    except FileNotFoundError as e:
        sys.exit(f"No encuentro {e.filename}.")
    except subprocess.CalledProcessError as e:
        sys.exit(f"adb: {(e.stderr if isinstance(e.stderr, str) else e.stderr.decode()).strip()}")
