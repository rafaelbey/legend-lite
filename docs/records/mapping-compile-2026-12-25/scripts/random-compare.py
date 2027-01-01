"""random-compare.py <answers> <answers> [shown]: the random models two builds answer differently, the first few shown;
exit 1 where there is one. The answers are RandomAnswers.java's."""
import collections
import sys


def answers(path):
    """Each model's lines, by its name."""
    of, lines = collections.OrderedDict(), None
    with open(path, encoding='utf-8', errors='replace') as f:
        for line in f:
            line = line.rstrip('\n')
            if line.startswith('== '):
                lines = of[line[3:]] = []
            elif lines is not None:
                lines.append(line)
    return of


one, other = answers(sys.argv[1]), answers(sys.argv[2])
shown = int(sys.argv[3]) if len(sys.argv) > 3 else 6
differ = [model for model in one if one[model] != other.get(model)]
every = [line for lines in one.values() for line in lines]
queries = [line for line in every if line.startswith('  Q ')]
print('%d models, %d that compile strictly, %d functions, %d queries (%d planned): %d models answered differently' % (
    len(one), sum('  strict: ok' in lines for lines in one.values()), sum('#0\t' in line or '#1\t' in line for line in every),
    len(queries), sum('\tSql[' in line for line in queries), len(differ)))
for model in differ[:shown]:
    a, b = one[model], other.get(model, [])
    print('--', model)
    for mark, lines in (('-', [line for line in a if line not in b]), ('+', [line for line in b if line not in a])):
        for line in lines[:4]:
            print('  ', mark, line[:330])
sys.exit(1 if differ else 0)
