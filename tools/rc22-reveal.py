"""Deterministic clock experiment, run at repo root with a Gradle 8.14.3 lib directory."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile

lib = Path(sys.argv[1]).resolve()
stdlib = next(lib.glob("kotlin-stdlib-*.jar"))
source = Path("app/src/main/kotlin/bot/openbot/nativeapp/ui/chat")


def read(name, old=False):
    path = source / (name + ".kt")
    if old:
        return subprocess.check_output(["git", "show", "243d55b:" + str(path)], text=True)
    return path.read_text()


def helpers(content):
    return content[content.index("fun safeCut"):content.index("\n}", content.index("object StreamReveal")) + 2]


# Run a single iteration of the old frame callback for each simulated vsync.
# The outer collectLatest cancelled the old loop at each new target.
motion = read("Motion", old=True)
loop = motion[motion.index("            var last ="):motion.index("            if (shown != pendingIndex)")]
init, frame = loop.split("while (pendingIndex < latest.length) {")
frame = "if (pendingIndex < latest.length) {" + frame.replace("withFrameNanos { now ->", "repeat(1) {")
content = read("Content")
clock = content[content.index("internal class RevealClock"):content.index("\n}", content.index("internal class RevealClock")) + 2]
cases = [
    ("rc21", helpers(read("Content", old=True)), "", init, frame),
    ("rc22", helpers(content) + "\n" + clock, "val clock = RevealClock(0)", "", "shown = clock.advance(latest, now)"),
]
with tempfile.TemporaryDirectory() as tmp:
    for name, definitions, setup, on_chunk, on_frame in cases:
        kt, jar = Path(tmp, "Experiment.kt"), Path(tmp, "run.jar")
        kt.write_text(definitions + """
fun main() {
    for (hz in listOf(90, 120)) {
        var shown = 0
        var emits = 0
        var latest = ""
        val step = 1_000_000_000L / hz
        """ + setup + """
        for (batch in 1..hz/3) {
            latest += "word123 "
            """ + on_chunk + """
            for (i in 1..3) {
                val now = (3*(batch-1)+i)*step
                val previous = shown
                """ + on_frame + """
                if (previous != shown) emits++
            }
        }
        println(""" + '"' + name + """ hz=$hz shown=$shown emits=$emits target=${latest.length}")
    }
}
""")
        subprocess.run(["java", "-cp", str(lib / "*"), "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                        "-no-stdlib", "-no-reflect", "-classpath", str(stdlib), str(kt), "-d", str(jar)], check=True)
        subprocess.run(["java", "-cp", os.pathsep.join((str(jar), str(stdlib))), "ExperimentKt"], check=True)
