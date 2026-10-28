import json, pprint
d = json.load(open(r'apps\mini-program\coverage\coverage-final.json', encoding='utf-8'))
k = [x for x in d if x.replace('\\','/').endswith('feed/index.vue')][0]
bm = d[k]['branchMap']
kk = list(bm.keys())[0]
pprint.pprint(bm[kk])
print('---b---')
pprint.pprint(d[k]['b'][kk])
