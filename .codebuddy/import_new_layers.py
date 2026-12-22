# -*- coding: utf-8 -*-
"""只导入 5 个新图层（河流/水面/危险区/政区/沿河村落），不碰其他表。已有数据的表跳过。"""
import sys

sys.path.insert(0, r'D:\github\JeecgBoot\sh_report_import')
import import_shmap as m  # noqa: E402
import psycopg2  # noqa: E402

DATA_DIR = r'D:\一期数据\空间数据\空间数据'

LAYERS = [
    ('river', 'sh_map_river', 'rivl_wata/RIVL.shp',
     {'RVCD': 'rvcd', 'RVNM': 'rvnm', 'GB': 'gb', 'RVTYPE': 'rvtype', 'LEVEL': 'rv_level', 'RVLEN': 'rvlen'},
     ('rv_level', 'rvlen')),
    ('water', 'sh_map_water', 'rivl_wata/WATA.shp',
     {'WSCD': 'wscd', 'WSNM': 'wsnm', 'WSTYPE': 'wstype', 'WSAREA': 'wsarea'}, ('wsarea',)),
    ('danger', 'sh_map_danger_zone', '危险区防治区/DANAD.shp',
     {'PID': 'pid', 'NAME': 'name', 'ADCD': 'adcd', 'WSCD': 'wscd'}, ()),
    ('admin', 'sh_map_admin_region', '政区/TabZQ_GS.shp',
     {'ADCD': 'adcd', 'ADNM': 'adnm', 'LEVELS': 'levels', 'SUPERIOR': 'superior'}, ('levels',)),
    ('village', 'sh_map_riverside_village', '政区/甘肃沿河村落.shp',
     {'ADCD': 'adcd', 'ADNM': 'adnm', 'LGTD': 'lgtd', 'LTTD': 'lttd', 'FHNL': 'fhnl'}, ('lgtd', 'lttd')),
]

conn = psycopg2.connect(host='127.0.0.1', port=5432, dbname='shreport_map', user='postgres', password='123456')
cur = conn.cursor()

# 基准编码集：流域面已在库，直接取表内编码做清洗基准
cur.execute('SELECT wscd FROM sh_map_watershed')
base_codes = [r[0] for r in cur.fetchall()]
print('基准编码(取自库内流域面):', len(base_codes))
cleaner = m.WscdCleaner(base_codes)

stats = {}
for key, table, rel, mapper, numeric in LAYERS:
    cur.execute(f'SELECT COUNT(*) FROM {table}')
    if cur.fetchone()[0] > 0:
        print(f'-- {table} 已有数据，跳过')
        continue
    rows = m.load_shp_layer(DATA_DIR + '\\' + rel.replace('/', '\\'), key, stats, mapper, numeric_keys=numeric)
    if not rows:
        print(f'-- {table} 无数据')
        continue
    vals = [(tuple(r[k] for k in mapper.values()) + (r['geom_json'],)) for r in rows]
    n = m.pg_insert(cur, table, vals)
    conn.commit()
    print(f'-- {table}: 入库 {n} 行（跳过 {stats.get(key + "_skipped", 0)}）')

cur.close()
conn.close()
print('完成')
