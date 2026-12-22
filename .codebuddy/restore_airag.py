# -*- coding: utf-8 -*-
"""从 db_backup 的 JSON 备份生成 airag_flow / airag_model 恢复 SQL。"""
import json
import collections

def esc(s):
    if s is None:
        return 'NULL'
    if not isinstance(s, str):
        s = str(s)
    return "'" + s.replace('\\', '\\\\').replace("'", "''") + "'"

# --- airag_flow: 8 flows, chain=NULL (designer save regenerates chain) ---
flows = json.load(open(r'D:\github\JeecgBoot\db_backup\airag_flow_design_backup_20261101.json', encoding='utf-8'))
lines = ['-- restore airag_flow from backup 20261101 (chain NULL, regenerate via designer save)']
for f in flows:
    row = [esc(f['id']), esc('admin'), 'NOW()', esc('admin'), 'NOW()', esc('A04'), 'NULL',
           esc('jeecg'), esc(f['name']), 'NULL', 'NULL', 'NULL', esc(f['design']), esc('enable'), 'NULL', 'NULL']
    lines.append('INSERT INTO airag_flow (id, create_by, create_time, update_by, update_time, sys_org_code, '
                 'tenant_id, application_name, name, descr, icon, chain, design, status, metadata, trigger_cron) '
                 'VALUES (' + ', '.join(row) + ');')

# --- airag_model: upsert 9 models ---
models = json.load(open(r'D:\github\JeecgBoot\db_backup\airag_model_backup_20261102.json', encoding='utf-8'))
cols = ['id', 'create_by', 'create_time', 'update_by', 'update_time', 'sys_org_code', 'tenant_id',
        'name', 'provider', 'model_name', 'credential', 'base_url', 'model_type', 'model_params',
        'activate_flag', 'iz_default']
upd = ', '.join(c + '=VALUES(' + c + ')' for c in cols if c != 'id')
lines.append('')
lines.append('-- upsert airag_model from backup 20261102')
for m in models:
    vals = [esc(m.get(c)) for c in cols]
    lines.append('INSERT INTO airag_model (' + ', '.join(cols) + ') VALUES (' + ', '.join(vals) + ') '
                 'ON DUPLICATE KEY UPDATE ' + upd + ';')

out = r'D:\github\JeecgBoot\db_backup\restore_airag_20261120.sql'
open(out, 'w', encoding='utf-8').write('\n'.join(lines) + '\n')
print('sql written:', out)
print('flows:', len(flows), '| models:', len(models))
print('tenant_id values:', dict(collections.Counter(str(m.get('tenant_id')) for m in models)))
