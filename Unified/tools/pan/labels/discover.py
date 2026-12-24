"""Incremental candidate discovery only. Never change playback decisions."""
import json, sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import scan

video, checkpoint = map(Path, sys.argv[1:3])
state = scan.read(checkpoint) if checkpoint.exists() else dict(start=0, decisions=[])
meta = scan.info(video)
fps = meta['fps']
for _ in range(3):
    start = state['start']
    length = min(48, meta['seconds'] - start)
    if length < 2 or abs(fps - 24) > .05 or meta.get('color_transfer') in ('smpte2084', 'arib-std-b67'):
        state['finished'] = True
        break
    frames = scan.decode(video, meta, start, length)
    for x, y, axis in scan.coarse(frames, start, fps):
        if .6 <= y-x <= 15:
            state['decisions'].append([x, y, 'coarse'])
    state['start'] += length - 1
scan.save(checkpoint, state)
