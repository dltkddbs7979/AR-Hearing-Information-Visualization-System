#!/usr/bin/env python3
import csv,sys,statistics
from pathlib import Path
if len(sys.argv)!=3: raise SystemExit('usage: python scripts/metrics_csv.py logcat.txt metrics.csv')
rows=[]
for line in Path(sys.argv[1]).read_text(errors='replace').splitlines():
    if 'KLS_METRIC' not in line or 'id=' not in line: continue
    pairs=dict(part.split('=',1) for part in line[line.index('id='):].split(',') if '=' in part)
    rows.append(pairs)
keys=['id','final','callback_to_state_ms','faces','fps','inference_ms','matched']
with open(sys.argv[2],'w',newline='') as f:
    w=csv.DictWriter(f,fieldnames=keys,extrasaction='ignore');w.writeheader();w.writerows(rows)
for key in ('callback_to_state_ms','inference_ms','fps'):
    values=sorted(float(row[key]) for row in rows if key in row)
    if values: print(key,'n=',len(values),'median=',statistics.median(values),'p95=',values[max(0,(__import__('math').ceil(.95*len(values))-1))])
