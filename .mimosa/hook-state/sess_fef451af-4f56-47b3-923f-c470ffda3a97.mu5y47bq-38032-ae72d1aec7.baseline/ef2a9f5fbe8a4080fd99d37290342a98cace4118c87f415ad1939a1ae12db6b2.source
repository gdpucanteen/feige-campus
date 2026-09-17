# -*- coding: utf-8 -*-
"""Fix batch4: MP 3.5.12 getOne(Wrapper,boolean) -> selectOne(Wrapper,boolean) 2-arg."""
import io

p = r'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch4Test.java'
s = io.open(p, encoding='utf-8').read()

def rep(old, new, count=1):
    global s
    n = s.count(old)
    assert n == count, 'pattern count=%d (want %d): %r' % (n, count, old[:80])
    s = s.replace(old, new)

# remove debug block
rep('''        System.out.println("DBG baseMapper same? " + (ReflectionTestUtils.getField(svc, "baseMapper") == mapper));
        for (java.lang.reflect.Field f : UserServiceImpl.class.getSuperclass().getDeclaredFields()) {
            if (f.getName().toLowerCase().contains("mapper") || f.getName().toLowerCase().contains("base")) {
                f.setAccessible(true);
                Object v = f.get(svc);
                System.out.println("DBG field " + f.getName() + " == mapper? " + (v == mapper) + " class=" + (v == null ? "null" : v.getClass().getName()));
            }
        }
        when(mapper.selectOne(any())).thenAnswer(inv -> { System.out.println("DBG selectOne called: " + inv.getArgument(0)); return u1; });
        when(mapper.selectList(any())).thenAnswer(inv -> { System.out.println("DBG selectList called: " + inv.getArgument(0)); return java.util.Collections.singletonList(u1); });''',
'''        when(mapper.selectOne(any(), anyBoolean())).thenReturn(u1);''')

# loginByPhone: selectList(singletonList(X)) -> selectOne(any(),anyBoolean())->X  (u1 already fixed by debug-removal)
for var, name in [('banned', 'banned'), ('cool', 'cool'), ('gone', 'gone'), ('u5', 'u5')]:
    rep('''        when(mapper.selectList(any())).thenReturn(java.util.Collections.singletonList(%s));''' % name,
        '''        when(mapper.selectOne(any(), anyBoolean())).thenReturn(%s);''' % var)

# loginByWechat
rep('''        when(mapper.selectList(any())).thenReturn(java.util.Collections.singletonList(existing));''',
    '''        when(mapper.selectOne(any(), anyBoolean())).thenReturn(existing);''')

# bbs: selectList(singletonList(config)) -> selectOne(any(),anyBoolean())->config
rep('''        when(bbsMapper.selectList(any())).thenReturn(java.util.Collections.singletonList(config));''',
    '''        when(bbsMapper.selectOne(any(), anyBoolean())).thenReturn(config);''')
rep('''        when(bbsMapper.selectList(any())).thenReturn(null).thenReturn(java.util.Collections.singletonList(config));''',
    '''        when(bbsMapper.selectOne(any(), anyBoolean())).thenReturn(null).thenReturn(config);''')

io.open(p, 'w', encoding='utf-8', newline='').write(s)
print('selectOne 2-arg fixes applied')
