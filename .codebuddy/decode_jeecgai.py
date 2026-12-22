# -*- coding: utf-8 -*-
"""解码 .jeecgai 导出文件，对比 db_backup 设计，输出 chain。"""
import base64
import json
import glob
import os

base = r'D:\github\JeecgBoot\ai_flows'
out = {}
for fp in sorted(glob.glob(base + r'\*.jeecgai')):
    raw = open(fp, encoding='ascii').read().strip()
    d = json.loads(base64.b64decode(raw).decode('utf-8'))
    cfg = d.get('flowConfig', d)
    name = cfg.get('name')
    out[name] = cfg
    print(f"--- {os.path.basename(fp)} -> name={name} id={cfg.get('id')} status={cfg.get('status')}")
    print(f"    keys={sorted(cfg.keys())}")
    chain = cfg.get('chain') or ''
    print(f"    chain({len(chain)}): {chain[:120]}...")

# 对比 db_backup 的 design
print()
print('=' * 30, '对比 db_backup design', '=' * 30)
flows = json.load(open(r'D:\github\JeecgBoot\db_backup\airag_flow_design_backup_20261101.json', encoding='utf-8'))
for f in flows:
    cfg = out.get(f['name'])
    if cfg is None:
        print(f"{f['name']}: jeecgai 中不存在")
        continue
    jeecgai_design = cfg.get('design')
    same = jeecgai_design == f['design']
    print(f"{f['name']}: design {'相同' if same else '不同 (jeecgai=' + str(len(jeecgai_design or '')) + ' backup=' + str(len(f['design'])) + ')'}")

json.dump(out, open(r'D:\github\JeecgBoot\.codebuddy\jeecgai_decoded.json', 'w', encoding='utf-8'),
          ensure_ascii=False, indent=1)
print('\ndecoded saved')
