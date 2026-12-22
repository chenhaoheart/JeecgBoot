# -*- coding: utf-8 -*-
"""只导入 126 个小流域图层到 sh_map_watershed（其他表不动）。"""
import sys
import json

sys.path.insert(0, r'D:\github\JeecgBoot\sh_report_import')
import import_shmap as m  # noqa: E402

import psycopg2  # noqa: E402

DATA_DIR = r'D:\一期数据\空间数据\空间数据'

ws_shp = m.find_watershed_shp(DATA_DIR)
print('流域 shp:', ws_shp)

# 基准编码集（同 main() 逻辑）
pre_reader = m.shapefile.Reader(ws_shp, encoding='gbk')
idx = [f[0] for f in pre_reader.fields if f[0] != 'DeletionFlag'].index('WSWSCD')
base_codes = [rec[idx] for rec in pre_reader.records()]
print('基准编码:', len(base_codes))

cleaner = m.WscdCleaner(base_codes)
stats = {'watershed_skipped': 0}
rows = m.load_watershed(DATA_DIR, cleaner, stats)
print('解析流域面:', len(rows), '（跳过', stats['watershed_skipped'], '，去重', stats.get('watershed_dup', 0), '）')
for c, n in sorted(cleaner.unmapped.items()):
    print('  未命中基准编码(按原样入库):', c, 'x', n)

if not rows:
    sys.exit('没有可导入的流域面')

conn = psycopg2.connect(host='127.0.0.1', port=5432, dbname='shreport_map', user='postgres', password='123456')
cur = conn.cursor()
cur.execute('SELECT COUNT(*) FROM sh_map_watershed')
cnt = cur.fetchone()[0]
if cnt > 0:
    sys.exit(f'sh_map_watershed 已有 {cnt} 行，先清空再导（不自动覆盖）')
cur.execute(open(r'D:\github\JeecgBoot\sh_report_import\pgsql_ddl.sql', encoding='utf-8').read())
conn.commit()

vals = []
for r in rows:
    bb = m.geom_bbox(json.loads(r['geom_json']))
    vals.append((
        r['wscd'], r['wsnm'], r['wsarea'], r['wsperi'], r['wsslp'],
        r['center_lng'], r['center_lat'], r['center_elv'],
        r['outlet_lng'], r['outlet_lat'], r['outlet_elv'], r['max_elv'],
        r['river_name'], r['alias_name'], r['jizhen_count'], r['village_count'],
        r['gully_count'], r['reservoirs'], r['attrs'], r['geom_json'],
        bb[0], bb[1], bb[2], bb[3]))
n = m.pg_insert(cur, 'sh_map_watershed', vals)
conn.commit()
cur.execute('SELECT COUNT(*), COUNT(DISTINCT wscd) FROM sh_map_watershed')
total, distinct = cur.fetchone()
print(f'入库完成: {n} 行，表内 {total} 行 / {distinct} 个编码')
cur.close()
conn.close()
