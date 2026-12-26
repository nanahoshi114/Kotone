"""Create standalone synthetic Kotone device fixtures. No adb, player, or network access."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import struct
import subprocess
import tempfile
import wave


def encode(*args):
    subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-n", *args], check=True)


def chapters(out, temp):
    # QuickTime reference chapters only; include short boundaries and a seek beyond one hour.
    marks = [0, 30, 60, 3600, 3870, 3900]
    names = ["Intro", "星空", "Long", "Hour", "Final"]
    meta = temp / "chapters.txt"
    data = ";FFMETADATA1\n"
    for start, end, name in zip(marks, marks[1:], names):
        data += f"[CHAPTER]\nTIMEBASE=1/1000\nSTART={start*1000}\nEND={end*1000}\ntitle={name}\n"
    meta.write_text(data, encoding="utf-8")
    path = out / "chapter-65m.m4b"
    # Quiet 300 ms marker every 30 seconds, silence otherwise.
    encode("-f", "lavfi", "-i", r"aevalsrc=if(lt(mod(t\,30)\,0.3)\,0.04*sin(2*PI*440*t)\,0):s=24000:d=3900",
           "-f", "ffmetadata", "-i", meta, "-map", "0:a", "-map_metadata", "1", "-map_chapters", "1",
           "-c:a", "aac", "-movflags", "+disable_chpl+faststart", "-f", "ipod", path)
    raw = path.read_bytes()
    if b"chpl" in raw or b"chap" not in raw:
        raise ValueError("Expected QuickTime chapters without Nero chpl")
    info = json.loads(subprocess.check_output([
        "ffprobe", "-v", "error", "-show_chapters", "-of", "json", path
    ]))
    actual = [(float(c["start_time"]), float(c["end_time"]), c["tags"]["title"]) for c in info["chapters"]]
    if actual != list(zip(marks, marks[1:], names)):
        raise ValueError(actual)


def id3(key, body):
    return key + struct.pack(">I", len(body)) + b"\0\0" + body


def lyrics(out, temp, rate, synced):
    raw = temp / f"{rate}.mp3"
    if not raw.exists():
        encode("-f", "lavfi", "-i", f"anullsrc=r={rate}:cl=mono", "-t", "25", "-c:a", "libmp3lame",
               "-b:a", "48k", "-write_xing", "0", "-id3v2_version", "0", raw)
    name = f"sylt-{rate}" if synced else "plain"
    frames = b""
    if synced:
        # ID3v2.3 SYLT format 1: count MPEG audio frames, not milliseconds.
        rows = b"".join(f"{rate} frame {n}".encode() + b"\0" + struct.pack(">I", n)
                        for n in (100, 300, 500, 700))
        frames += id3(b"SYLT", b"\0eng\x01\x01\0" + rows)
    lines = "\n".join(f"{name} line {i:02d}" for i in range(1, 81))
    frames += id3(b"USLT", b"\0eng\0" + lines.encode())
    size = bytes((len(frames) >> n) & 127 for n in (21, 14, 7, 0))
    (out / f"{name}.mp3").write_bytes(b"ID3\x03\0\0" + size + frames + raw.read_bytes())


def channels(out, count):
    # Low-level locator signals, not full-scale limiter stress stimuli.
    with wave.open(str(out / ("stereo.wav" if count == 2 else "mono.wav")), "wb") as w:
        w.setparams((count, 2, 48000, 0, "NONE", "not compressed"))
        for section in range(3):
            frames = bytearray()
            for n in range(48000 * 5):
                envelope = min(1, n / 480, (239999 - n) / 480)
                sample = round(2048 * envelope * math.sin(2 * math.pi * 440 * n / 48000))
                if count == 2:
                    frames.extend(struct.pack("<hh", 0 if section == 1 else sample, 0 if section == 0 else sample))
                else:
                    frames.extend(struct.pack("<h", sample))
            w.writeframes(frames)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="new directory, must not exist")
    out = parser.parse_args().output
    out.mkdir()
    with tempfile.TemporaryDirectory() as tmp:
        temp = Path(tmp)
        chapters(out, temp)
        lyrics(out, temp, 24000, True)
        lyrics(out, temp, 44100, True)
        lyrics(out, temp, 44100, False)
    channels(out, 1)
    channels(out, 2)
    (out / "binding.lrc").write_text("[00:01.00]Manual A\n[00:09.00]Manual B\n", encoding="utf-8")
    manifest = "".join(f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n" for p in sorted(out.iterdir()))
    (out / "SHA256SUMS").write_text(manifest, encoding="utf-8")
    print(manifest, end="")


if __name__ == "__main__":
    main()
