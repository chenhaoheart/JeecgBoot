# -*- coding: utf-8 -*-
"""检查空间数据 geojson 图层的要素数与属性字段。"""
import json
import os

base = r'D:\一期数据\省平台数据汇总_V20260208_修订版_合并之后直接入库格式（不含隐患tif）\空间数据'
for name in ['保护对象分布', '断面平面位置', '隐患要素分布']:
    fp = os.path.join(base, name + '.geojson')
    d = json.load(open(fp, encoding='utf-8'))
    feats = d.get('features', [])
    props = list(feats[0]['properties'].keys()) if feats else []
    geom_types = {f['geometry']['type'] for f in feats if f.get('geometry')}
    print(f"{name}: {len(feats)} features, geometry={geom_types}")
    print(f"  props: {props}")
    # wscd 字段的取值样本
    for key in ('wscd', 'WSWSCD', 'wswscd', 'lybm'):
        vals = {f['properties'].get(key) for f in feats if f['properties'].get(key)}
        if vals:
            print(f"  {key}: {len(vals)} unique, e.g. {sorted(vals)[:3]}")
            break
