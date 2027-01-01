"""Split lite's bootstrap SQL into its lets and the final SELECT. usage: from split import ctes"""
import re
def ctes(src):
    i = 5; out = []
    while True:
        m = re.compile(r'(__let\d+) AS \(').match(src, i)
        if not m: break
        depth = 0; j = m.end() - 1; q = None
        while True:
            ch = src[j]
            if q:
                if ch == q: q = None
            elif ch in "'\"": q = ch
            elif ch == '(': depth += 1
            elif ch == ')':
                depth -= 1
                if depth == 0: break
            j += 1
        out.append((m.group(1), src[m.end():j])); i = j + 1
        while src[i] in ', \n': i += 1
    return out, src[i:]
