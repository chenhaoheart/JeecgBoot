# -*- coding: utf-8 -*-
"""在 aiflow 前端包里找设计器路由模式和保存调用。"""
import re
import glob

base = r'D:\github\JeecgBoot\jeecgboot-vue3\node_modules\.pnpm\@jeecg+aiflow@3.9.5-beta\node_modules\@jeecg\aiflow'
seen = set()
for fp in glob.glob(base + r'\*.mjs'):
    s = open(fp, encoding='utf-8').read()
    for m in re.finditer(r'''['"`](/process[^'"`]{0,80})['"`]''', s):
        key = m.group(1)
        if key not in seen:
            seen.add(key)
            print(fp.split('\\')[-1], '->', key)
