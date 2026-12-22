# -*- coding: utf-8 -*-
"""分析 8 个山洪报告流程设计的节点/边拓扑。"""
import json

flows = json.load(open(r'D:\github\JeecgBoot\db_backup\airag_flow_design_backup_20261101.json', encoding='utf-8'))
flows.sort(key=lambda f: f['name'])

for f in flows:
    d = json.loads(f['design'])
    nodes = d.get('nodes', [])
    edges = d.get('edges', [])
    print('=' * 20, f['name'], '=' * 20)
    print('nodes:', len(nodes), 'edges:', len(edges))
    succ = {}
    for e in edges:
        succ.setdefault(e['sourceNodeId'], []).append(e['targetNodeId'])
    for n in nodes:
        nid = n['id']
        typ = n.get('type')
        nxt = succ.get(nid, [])
        txt = n.get('properties', {}).get('text', '')
        print(f"  [{typ:12}] {nid:28} '{txt}' -> {nxt}")
