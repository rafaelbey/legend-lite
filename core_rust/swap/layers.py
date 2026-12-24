"""layers.py: what a swapped LAYER of main's Java is, for the scripts of bar item 5 (layer_census.py, reach_report.py,
entry_points.py). The same facts as com.legend.corerust.reach.ReachLayer (the agent and the tests): keep the two alike.

  packages   the layer's packages, as internal-name prefixes (com/legend/parser/)
  overlay    the overlay's jars of the layer (core_rust/<jar>): an origin in one of them is the hand-off itself
  shadows    those of them that hold classes of the layer's own packages (the shadows and the provider door)
  sentinel   a class the overlay shadows: a JVM whose class path's first one is core_rust's is SWAPPED
  tables     the tables' file-name prefix (core_rust/swap/<layer>/<PREFIX>_ENTRY_POINTS.tsv, _REACH.tsv)"""
LAYERS = {
    'parser': {
        'packages': ('com/legend/parser/', 'com/legend/lexer/'),
        'overlay': ('libparser_doors.jar', 'librust_parser.jar', 'libffi.jar', 'libparser_token_probe_doors.jar'),
        'shadows': ('libparser_doors.jar', 'librust_parser.jar'),
        'sentinel': 'PmcdParser',
        'tables': 'PARSER',
    },
    'sql': {
        'packages': ('com/legend/sql/dialect/',),
        'overlay': ('libsql_doors.jar', 'librust_dialect.jar', 'libffi.jar'),
        'shadows': ('libsql_doors.jar', 'librust_dialect.jar'),
        'sentinel': 'AnsiSqlRenderer',
        'tables': 'SQL',
    },
}

def layer_arg(argv):
    """The layer a script's first argument names (taken off argv), or the parser's when it names none."""
    if len(argv) > 1 and argv[1] in LAYERS:
        return argv.pop(1)
    return 'parser'

def in_layer(layer, name):
    """True for a class of the layer, by internal or binary name."""
    n = name.replace('.', '/')
    return any(n.startswith(p) for p in LAYERS[layer]['packages'])
