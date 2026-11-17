#!/usr/bin/env python3
"""Collect bounded, device-specific Voicebar counters and optional native allocation stacks.

Example (after installing a profileable build):
  python3 tools/native_heap.py --serial 100.70.101.118:5555 --seconds 180 \
      --profile --out /tmp/voicebar-idle

Does not launch, stop, install or change app settings. With --profile, Perfetto temporarily
samples allocations and writes a trace on the phone; it is pulled and removed after collection.
The output stays local: load heap.pftrace in ui.perfetto.dev to inspect allocation call stacks.
"""

import argparse
import csv
import datetime
import pathlib
import re
import subprocess
import time

PACKAGE = "com.ryderdavid.voicebar"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Explicit ADB device serial; never inferred")
    parser.add_argument("--out", required=True, type=pathlib.Path, help="New local output directory")
    parser.add_argument("--seconds", type=int, default=180)
    parser.add_argument("--interval", type=int, default=15)
    parser.add_argument("--profile", action="store_true", help="Also record heapprofd allocation stacks")
    parser.add_argument("--allow-stopped", action="store_true",
                        help="Keep absent-process samples until Voicebar starts naturally; never launch it")
    args = parser.parse_args()
    if not 1 <= args.seconds <= 86400 or args.interval < 1:
        parser.error("seconds must be 1..86400 and interval must be positive")
    if args.profile and args.seconds > 1800:
        parser.error("heap profiles are limited to 30 minutes; use counters alone for longer runs")
    adb = ["adb", "-s", args.serial]

    def run(*cmd, **kwargs):
        return subprocess.run(adb + list(cmd), capture_output=True, text=True, timeout=30,
                              check=True, **kwargs).stdout

    if not args.allow_stopped:
        if run("get-state").strip() != "device":
            parser.error("device is not authorized/online")
        process = subprocess.run(adb + ["shell", "pidof", PACKAGE], capture_output=True,
                                 text=True, timeout=30)
        if process.returncode != 0 or not process.stdout.strip():
            parser.error("Voicebar is not running; launch it yourself before collecting")
    # Refuse to mix separate experiments or overwrite an earlier trace.
    args.out.mkdir(parents=True, exist_ok=False)
    log = (args.out / "events.log").open("w")
    def start_logcat():
        return subprocess.Popen(adb + ["logcat", "-v", "epoch", "-T", "1", "-s",
                                       "VoicebarMemory:I", "*:S"], stdout=log, stderr=log)

    logcat = start_logcat()
    trace = None
    trace_output = None
    remote = f"/data/misc/perfetto-traces/voicebar-{time.time_ns()}.pftrace"
    try:
        if args.profile:
            config = f'''buffers {{ size_kb: 32768 fill_policy: RING_BUFFER }}
duration_ms: {args.seconds * 1000}
data_sources {{ config {{ name: "android.heapprofd"
  heapprofd_config {{
    sampling_interval_bytes: 524288
    process_cmdline: "{PACKAGE}"
    shmem_size_bytes: 67108864
    continuous_dump_config {{ dump_phase_ms: 0 dump_interval_ms: 10000 }}
  }}
}} }}
'''
            (args.out / "config.pbtxt").write_text(config)
            trace_output = (args.out / "perfetto.log").open("w")
            trace = subprocess.Popen(adb + ["shell", "perfetto", "--txt", "-c", "-", "-o", remote],
                                     stdin=subprocess.PIPE, stdout=trace_output, stderr=trace_output,
                                     text=True)
            trace.stdin.write(config)
            trace.stdin.close()
        with (args.out / "memory.csv").open("w", newline="") as file:
            writer = csv.writer(file)
            writer.writerow(["time_utc", "elapsed_s", "pid", "native_size_kib", "native_alloc_kib",
                             "native_free_kib", "total_pss_kib", "total_swap_pss_kib", "total_rss_kib",
                             "status"])
            start = time.monotonic()
            index = 0
            while True:
                elapsed = time.monotonic() - start
                status = "stopped"
                try:
                    raw = run("shell", "dumpsys", "meminfo", PACKAGE)
                except subprocess.CalledProcessError as error:
                    raw = f"ADB unavailable ({error.returncode}): {error.stderr.strip()}\n"
                    status = "disconnected"
                except subprocess.TimeoutExpired:
                    raw = "ADB request timed out\n"
                    status = "disconnected"
                (args.out / f"meminfo-{index:05}.txt").write_text(raw)
                pid = re.search(r"MEMINFO in pid (\d+)", raw)
                if pid:
                    status = "running"
                    if logcat.poll() is not None:
                        logcat = start_logcat()
                native = re.search(r"^\s*Native Heap\s+(.+)$", raw, re.MULTILINE)

                def total(label):
                    match = re.search(r"\b" + label + r":\s*(\d+)", raw)
                    return match[1] if match else ""

                heaps = native[1].split()[-3:] if native else ["", "", ""]
                writer.writerow([datetime.datetime.now(datetime.timezone.utc).isoformat(),
                                 round(elapsed, 3), pid[1] if pid else "", *heaps,
                                 total("TOTAL PSS"), total("TOTAL SWAP PSS"), total("TOTAL RSS"), status])
                file.flush()
                print(f"{elapsed:.0f}s pid={pid[1] if pid else 'absent'} native_alloc_kib={heaps[1]}",
                      flush=True)
                index += 1
                remaining = args.seconds - (time.monotonic() - start)
                if remaining <= 0:
                    break
                time.sleep(min(args.interval, remaining))
        if trace is not None:
            if trace.wait(timeout=30) != 0:
                raise RuntimeError("Perfetto failed; inspect perfetto.log")
            run("pull", remote, str(args.out / "heap.pftrace"))
            run("shell", "rm", "-f", remote)
        print(f"Saved local diagnostics to {args.out}")
    finally:
        logcat.terminate()
        logcat.wait(timeout=5)
        log.close()
        if trace is not None and trace.poll() is None:
            # The on-device trace has its own duration limit, even if ADB disconnects.
            trace.terminate()
            trace.wait(timeout=5)
        if trace_output is not None:
            trace_output.close()


if __name__ == "__main__":
    main()
