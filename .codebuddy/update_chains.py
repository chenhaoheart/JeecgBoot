# -*- coding: utf-8 -*-
"""用 jeecgai 导出的 chain/metadata 更新已恢复的 airag_flow 行；09合并导出手工构造。"""
import json

def esc(s):
    if s is None:
        return 'NULL'
    if not isinstance(s, str):
        s = str(s)
    return "'" + s.replace('\\', '\\\\').replace("'", "''") + "'"

jeecgai = json.load(open(r'D:\github\JeecgBoot\.codebuddy\jeecgai_decoded.json', encoding='utf-8'))
flows = json.load(open(r'D:\github\JeecgBoot\db_backup\airag_flow_design_backup_20261101.json', encoding='utf-8'))

lines = ['-- update chain+metadata for restored airag_flow (from ai_flows/*.jeecgai, structure verified identical)']
for f in flows:
    name = f['name']
    cfg = jeecgai.get(name)
    if cfg is not None:
        chain, metadata = cfg['chain'], cfg.get('metadata')
    else:
        # 山洪报告_09合并导出: 线性 start -> enhanceJava(export1) -> end，按引擎 EL 规则构造
        assert name == '山洪报告_09合并导出', name
        chain = ('THEN(\n    start.tag(\'start-node\'), enhanceJava.tag(\'export1\'), '
                 'end.tag(\'end-node\')\n).tag("start-node")')
        metadata = json.dumps({'inputs': [{'field': 'batch_no', 'name': '批次号', 'type': 'string', 'required': True}],
                               'outputs': [{'field': 'result', 'name': '导出结果', 'type': 'string'}]},
                              ensure_ascii=False)
    lines.append(f'-- {name}')
    lines.append(f'UPDATE airag_flow SET chain={esc(chain)}, metadata={esc(metadata)} WHERE name={esc(name)} AND id={esc(f["id"])};')

out = r'D:\github\JeecgBoot\db_backup\update_chains_20261120.sql'
open(out, 'w', encoding='utf-8').write('\n'.join(lines) + '\n')
print('written:', out)
for f in flows:
    cfg = jeecgai.get(f['name'])
    print(f['name'], '| id match:', (cfg or {}).get('id') == f['id'])
