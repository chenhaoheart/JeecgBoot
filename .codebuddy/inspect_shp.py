# -*- coding: utf-8 -*-
"""检查新图层 shp 的字段/要素数/几何类型/坐标系。"""
import shapefile
import os

base = r'D:\一期数据\空间数据\空间数据'
targets = [
    ('126小流域图层', '126个小流域'),
    ('rivl_wata', 'RIVL'),
    ('rivl_wata', 'WATA'),
    ('危险区防治区', 'DANAD'),
    ('政区', 'TabZQ_GS'),
    ('政区', '甘肃沿河村落'),
]

for sub, name in targets:
    fp = os.path.join(base, sub, name)
    try:
        r = shapefile.Reader(fp, encoding='utf-8')
    except Exception:
        r = shapefile.Reader(fp, encoding='gbk')
    fields = [f[0] for f in r.fields if f[0] != 'DeletionFlag']
    shapes = r.shapes()
    gtypes = {s.shapeType for s in shapes[:50]}
    bbox = r.bbox
    print(f"=== {sub}/{name}: {len(r)} 要素, 几何类型={gtypes}")
    print(f"    bbox: {[round(x, 3) for x in bbox]}")
    print(f"    字段({len(fields)}): {fields}")
    rec = r.record(0)
    sample = dict(zip(fields, [str(v)[:30] for v in rec])) if len(r) else {}
    print(f"    首行: {sample}")
    # prj
    prj = fp + '.prj'
    if os.path.exists(prj):
        wkt = open(prj, encoding='utf-8', errors='replace').read()
        auth = [t for t in ['CGCS2000', 'WGS', '4490', '4326', 'Xian80', 'Beijing54'] if t.lower() in wkt.lower()]
        print(f"    prj: {auth if auth else wkt[:80]}")
    print()
