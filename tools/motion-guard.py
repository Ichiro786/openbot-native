#!/usr/bin/env python3
"""Fails when a diff removes motion code without adding it back.

Usage: python3 tools/motion-guard.py BASE [HEAD]

The beloved animations (predictive-back shrink, pinned carousel, Working sparkle,
progress arcs, fur coats and poses, streaming reveal, reaction chips, blur popout,
composer morph) live in Compose motion calls. A hunk that removes more of them than
it adds is listed, so a person decides whether the motion was replaced on purpose.
"""
import re
import subprocess
import sys

MOTION = re.compile(
    r"\b(animate\w*AsState|Animatable|updateTransition|rememberInfiniteTransition|infiniteRepeatable|"
    r"spring\(|tween\(|keyframes\s*\{|AnimatedVisibility|AnimatedContent|Crossfade|animateContentSize|"
    r"SharedTransitionLayout|sharedElement|sharedBounds|PredictiveBackHandler|BackMotion|"
    r"Modifier\.blur|\.blur\(|graphicsLayer|withFrameNanos|sparkle|Sparkle|progressArc|ProgressArc|Motion\.)"
)

def main() -> int:
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    base = sys.argv[1]
    head = sys.argv[2] if len(sys.argv) > 2 else "HEAD"
    diff = subprocess.run(["git", "diff", "-U0", f"{base}...{head}", "--", "app/src/main"],
                          check=True, capture_output=True, text=True).stdout
    problems = []
    file = None
    removed = added = 0
    hunk = None

    def close():
        if hunk and removed > added:
            problems.append(f"{file} {hunk}: removes {removed} motion lines, adds {added}")

    for line in diff.splitlines():
        if line.startswith("+++ "):
            close(); hunk = None; removed = added = 0
            file = line[6:] if line.startswith("+++ b/") else line[4:]
        elif line.startswith("@@"):
            close(); hunk = line.split("@@")[1].strip(); removed = added = 0
        elif line.startswith("-") and not line.startswith("---") and MOTION.search(line):
            removed += 1
        elif line.startswith("+") and not line.startswith("+++") and MOTION.search(line):
            added += 1
    close()
    if problems:
        print("Motion removed. Restore it, or say in the pull request why it changed:")
        print("\n".join(problems))
        return 1
    print("No motion removed.")
    return 0

if __name__ == "__main__":
    sys.exit(main())
