# -*- coding: utf-8 -*-
"""对比 jeecgai design 与 db_backup design 的图结构（节点 id/类型 + 边），输出结论。"""
import json

jeecgai = json.load(open(r'D:\github\JeecgBoot\.codebuddy\jeecgai_decoded.json', encoding='utf-8'))
flows = json.load(open(r'D:\github\JeecgBoot\db_backup\airag_flow_design_backup_20261101.json', encoding='utf-8'))

def graph(design_str):
    d = json.loads(design_str)
    nodes = sorted((n['id'], n.get('type')) for n in d.get('nodes', []))
    edges = sorted((e['sourceNodeId'], e['targetNodeId']) for e in d.get('edges', []))
    return nodes, edges

all_match = True
for f in sorted(flows, key=lambda x: x['name']):
    cfg = jeecgai.get(f['name'])
    if cfg is None:
        print(f, ': jeecgai 缺失')
        continue
    n1, e1 = graph(f['design'])
    n2, e2 = graph(cfg['design'])
    same = (n1 == n2) and (e1 == e2)
    all_match = all_match and same
    print(f"{f['name']}: 结构{'一致' if same else '不一致'}")
    if not same:
        only_b = set(n1) - set(n2)
        only_j = set(n2) - set(n1)
        print('   仅backup节点:', only_b, ' 仅jeecgai节点:', only_j)
        be1, be2 = set(e1), set(e2)
        print('   仅backup边:', be1 - be2, ' 仅jeecgai边:', be2 - be1)

print()
print('全部结构一致:', all_match)
