# -*- coding: utf-8 -*-
"""核实各 shp 的精确 shapeType 与 MultiPoint/Part 结构。"""
import shapefile

base = r'D:\一期数据\空间数据\空间数据'
for sub, name in [('126小流域图层', '126个小流域'), ('rivl_wata', 'RIVL'), ('rivl_wata', 'WATA'),
                  ('危险区防治区', 'DANAD'), ('政区', 'TabZQ_GS'), ('政区', '甘肃沿河村落')]:
    fp = base + '\\' + sub + '\\' + name
    r = shapefile.Reader(fp, encoding='gbk')
    types = {}
    for s in r.shapes():
        types[s.shapeType] = types.get(s.shapeType, 0) + 1
    names = {1: 'Point', 3: 'PolyLine', 5: 'Polygon', 8: 'MultiPoint', 15: 'PolygonZ', 23: 'PolyLineZ'}
    print(f"{sub}/{name}: " + ", ".join(f"{names.get(k, k)} x{v}" for k, v in sorted(types.items())))
    s0 = r.shapes()[0]
    print(f"    首要素 points={len(s0.points)} parts={list(s0.parts)[:5]}")
