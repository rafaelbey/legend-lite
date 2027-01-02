// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE STATEMENT THAT GOES ALONE, HELD TO MAIN'S JAVA (stage R, R3 step "stores", temporary T4; 2027-01-01).
//!
//! Main's `SqlDialect.renderAlone(SqlQuery)` (`e1ec68ff6f`: `sql/dialect/SqlDialect.java:45`, Snowflake's override
//! `Snowflake.java:227`; called for every planned statement, `planner/PlanMaker.java:1543`) over EVERY distinct query
//! input of the committed mir oracles (`LITE_ORACLES`: each `query.render`, `query.renderStatement` and
//! `query.renderAlone` line's MirJson, by dialect and configuration). The frozen lines hold no answer of it, so
//! `rust/oracles/mir/OpsArms.java alone` asked main's Java each distinct input and froze the answers as hashes
//! (`LITE_ALONE_ANSWERS`: `rust/oracles/mir/alone-answers.tsv.zst`, a row `dialect, config, fnv(MirJson text),
//! statement|throws, fnv(answer), class, alone, fnv(sql)`; the answer's text is `statement\0<sql>\0<binds>\0<regions>
//! \0<sites>` -- the lists as Java prints them, as the frozen statements hold them -- and, ONLY where the statement
//! goes alone, `\0alone\0<the settings map as Java prints it>`; or `throws\0<class>\0<message>`).
//!
//! Each dialect CALLED DIRECTLY (`SqlDialect::render_alone` on a fresh dialect made as the seam makes it) answers every
//! one identically. Counted apart, as the inline differential counts them: an answer of Java's that is a JDK crash
//! (a `java.lang` class), held as a refusal of the same class; an input in the seam's tagged form, which main's own
//! MirJson reads none of (no Java answer). Any other input with no row, and any input the library's reader refuses,
//! is a difference. Printed per dialect, and written to `LITE_DIALECT_COUNTS_OUT` (`alone-counts.tsv`,
//! `alone-different.txt`) where that is set: the inputs, the identical, the two counted apart, how many of Java's
//! answers go alone, and of the different how many write Java's SQL text (a difference in the lists' text alone).
//! With `LITE_ALONE_COUNTS` the rows are the committed ones exactly (`tests/alone-counts.tsv`).
//!
//! `RenderedStatement.named` is not held: named rendering is refused under the swap (ruling 72).
//!
//! This file replaces nothing: `dialect_differential.rs`' Rust-only property test of the same op
//! (`render_alone_is_the_statement_of_a_run_or_goes_alone_over_every_frozen_query`) stands beside it.

use lite_dialect::seam::open;
use lite_dialect::statement::list_text;
use lite_dialect::{Refusal, RenderedStatement, SqlDialect};
use lite_json::{Node, Obj, parse_with_depth, to_compact};
use lite_sql::{MAX_DEPTH, read_query};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fmt::Write as _;
use std::io::{BufRead, BufReader};

const SHOWN: usize = 30;

const DIALECTS: [&str; 12] = [
    "DuckDb",
    "H2",
    "Postgres",
    "SQLite",
    "Trino",
    "Databricks",
    "ClickHouse",
    "BigQuery",
    "Snowflake",
    "MariaDb",
    "MySql",
    "MongoDb",
];

/// The classes of a JDK crash (the stage B lead's rule, 2026-11-30: a raw `java.lang` exception out of the renderer,
/// never a refusal main wrote) -- `dialect_differential.rs`' list.
const JDK_CRASHES: [&str; 6] = [
    "java.lang.IndexOutOfBoundsException",
    "java.lang.ArrayIndexOutOfBoundsException",
    "java.lang.StringIndexOutOfBoundsException",
    "java.lang.ClassCastException",
    "java.lang.NullPointerException",
    "java.util.NoSuchElementException",
];

/// 64-bit FNV-1a of a text's UTF-8 bytes (`OpsArms.fnv`).
fn fnv(text: &str) -> u64 {
    text.bytes().fold(0xcbf2_9ce4_8422_2325, |h, b| {
        (h ^ u64::from(b)).wrapping_mul(0x0100_0000_01b3)
    })
}

/// A fresh dialect, made as the seam makes it.
fn fresh(dialect: &str, config: Option<&Obj>) -> Result<Box<dyn SqlDialect>, Refusal> {
    let mut spec = Obj::new();
    spec.insert("dialect", Node::Str(dialect.to_owned()));
    spec.insert("server", Node::Null);
    if let Some(config) = config {
        for (k, v) in config.iter() {
            spec.insert(k, v.clone());
        }
    }
    open(&to_compact(&Node::Obj(spec)))
}

/// The text of a line's MirJson, exactly as Java wrote it (between `"mir":` and the last `,"answer":`).
fn raw_mir(line: &str) -> &str {
    line.find(",\"mir\":")
        .and_then(|start| line.rfind(",\"answer\":").map(|end| &line[start + 7..end]))
        .unwrap_or_else(|| panic!("a line without a mir and an answer: {}", &line[..line.len().min(200)]))
}

/// A statement's answer as `OpsArms.java alone` hashes it.
fn answer_text(s: &RenderedStatement) -> String {
    let mut text = format!(
        "statement\0{}\0{}\0{}\0{}",
        s.sql,
        list_text(&s.binds),
        list_text(&s.regions),
        list_text(&s.sites)
    );
    if let Some(beside) = &s.alone {
        let _ = write!(text, "\0alone\0{}", map_text(beside));
    }
    text
}

/// `{a=b, c=d}`: a Java `Map`'s `toString`.
fn map_text(m: &[(String, String)]) -> String {
    let mut out = String::from("{");
    for (i, (k, v)) in m.iter().enumerate() {
        if i > 0 {
            out.push_str(", ");
        }
        let _ = write!(out, "{k}={v}");
    }
    out.push('}');
    out
}

/// One row of main's answers.
struct Java {
    statement: bool,
    hash: u64,
    class: String,
    alone: String,
    sql: Option<u64>,
}

// per dialect: inputs, identical, Java's JDK crash answered by a refusal of the class, tagged form (no Java answer),
// of Java's answers how many go alone, different, of the different those writing Java's SQL text
const INPUTS: usize = 0;
const IDENTICAL: usize = 1;
const CRASH: usize = 2;
const TAGGED: usize = 3;
const ALONE: usize = 4;
const DIFFERENT: usize = 5;
const SAME_SQL: usize = 6;

#[test]
#[ignore = "reads the JVM's oracles and main's renderAlone answers: LITE_ORACLES, LITE_ALONE_ANSWERS"]
fn render_alone_answers_as_java_does_over_every_frozen_query() {
    let path = std::env::var("LITE_ALONE_ANSWERS").expect("LITE_ALONE_ANSWERS is unset: it names alone-answers.tsv");
    let oracles = std::env::var("LITE_ORACLES")
        .expect("LITE_ORACLES is unset: it names the JVM's oracle files (JSON lines), separated by whitespace");
    let oracles: Vec<String> = oracles.split_whitespace().map(str::to_owned).collect();
    assert!(!oracles.is_empty(), "LITE_ORACLES names no file");
    let stack_mb: usize = std::env::var("LITE_DIALECT_STACK_MB")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(256);
    let (rows, different) = std::thread::Builder::new()
        .stack_size(stack_mb << 20)
        .spawn(move || {
            let mut java: HashMap<(String, String, u64), Java> = HashMap::new();
            let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{path}: {e}"));
            for row in text.lines().filter(|l| !l.starts_with('#')) {
                let f: Vec<&str> = row.split('\t').collect();
                assert_eq!(f.len(), 8, "{path}: a row of eight fields: {row}");
                let hex = |h: &str| u64::from_str_radix(h, 16).unwrap_or_else(|e| panic!("{path}: {h}: {e}"));
                let before = java.insert(
                    (f[0].to_owned(), f[1].to_owned(), hex(f[2])),
                    Java {
                        statement: f[3] == "statement",
                        hash: hex(f[4]),
                        class: f[5].to_owned(),
                        alone: f[6].to_owned(),
                        sql: (f[7] != "-").then(|| hex(f[7])),
                    },
                );
                assert!(before.is_none(), "{path}: an input twice: {row}");
            }
            let mut counts: BTreeMap<String, [usize; 7]> = BTreeMap::new();
            let mut different = Vec::new();
            let mut seen: HashSet<(String, String, u64)> = HashSet::new();
            for file in &oracles {
                let name = file.rsplit(['/', '\\']).next().unwrap_or(file).to_owned();
                let f = std::fs::File::open(file).unwrap_or_else(|e| panic!("cannot open {file}: {e}"));
                for (i, line) in BufReader::new(f).lines().enumerate() {
                    let line = line.unwrap_or_else(|e| panic!("{file}:{}: {e}", i + 1));
                    if !line.contains(",\"op\":\"query.render\",")
                        && !line.contains(",\"op\":\"query.renderStatement\",")
                        && !line.contains(",\"op\":\"query.renderAlone\",")
                    {
                        continue;
                    }
                    let at = format!("{name}:{}", i + 1);
                    let dialect = line["{\"dialect\":\"".len()..].split('"').next().unwrap().to_owned();
                    if !DIALECTS.contains(&dialect.as_str()) {
                        continue; // a constructed line: no dialect's answer
                    }
                    // the first dump's lines name no configuration: null
                    let config = match line
                        .find(",\"config\":")
                        .filter(|at| *at < line.find(",\"mir\":").unwrap())
                    {
                        Some(at) => line[at + 10..at + 10 + line[at + 10..].find(",\"fresh\":").unwrap()].to_owned(),
                        None => "null".to_owned(),
                    };
                    let raw = raw_mir(&line);
                    let key = (dialect.clone(), config.clone(), fnv(raw));
                    if !seen.insert(key.clone()) {
                        continue;
                    }
                    let n = counts.entry(dialect.clone()).or_default();
                    n[INPUTS] += 1;
                    let Some(j) = java.get(&key) else {
                        if raw.contains("\"_type\":\"tagged\"") || raw.contains("\"_type\":\"taggedList\"") {
                            n[TAGGED] += 1;
                        } else {
                            n[DIFFERENT] += 1;
                            different.push(format!("{at} {dialect}: main's answers hold no row of this input"));
                        }
                        continue;
                    };
                    if j.alone != "-" {
                        n[ALONE] += 1;
                    }
                    let config = parse_with_depth(&config, MAX_DEPTH).unwrap();
                    let mir = parse_with_depth(raw, MAX_DEPTH).unwrap();
                    let query = match read_query(mir.as_obj().unwrap()) {
                        Ok(q) => q,
                        Err(e) => {
                            n[DIFFERENT] += 1;
                            different.push(format!("{at} {dialect}: the library's reader refuses the input: {e:?}"));
                            continue;
                        }
                    };
                    let rust = fresh(&dialect, config.as_obj().ok()).and_then(|d| d.render_alone(query));
                    let (rust_hash, rust_class) = match &rust {
                        Ok(s) => (fnv(&answer_text(s)), "-"),
                        Err(r) => (fnv(&format!("throws\0{}\0{}", r.class, r.message)), r.class),
                    };
                    if rust.is_ok() == j.statement && rust_hash == j.hash {
                        n[IDENTICAL] += 1;
                    } else if !j.statement && JDK_CRASHES.contains(&j.class.as_str()) && rust_class == j.class {
                        n[CRASH] += 1;
                    } else {
                        n[DIFFERENT] += 1;
                        let same_sql = matches!((&rust, j.sql), (Ok(s), Some(h)) if fnv(&s.sql) == h);
                        if same_sql {
                            n[SAME_SQL] += 1;
                        }
                        different.push(format!(
                            "{at} {dialect}: java {} {:016x} {} alone {}{}, rust {}",
                            if j.statement { "statement" } else { "throws" },
                            j.hash,
                            j.class,
                            j.alone,
                            if same_sql { " (the same SQL text)" } else { "" },
                            match &rust {
                                Ok(s) => format!(
                                    "alone {} statement {}",
                                    s.alone.as_deref().map_or("-".to_owned(), map_text),
                                    &s.sql[..s.sql.len().min(300)]
                                ),
                                Err(r) => format!("{r}"),
                            }
                        ));
                    }
                }
            }
            let mut rows = String::new();
            for (dialect, n) in &counts {
                let _ = writeln!(
                    rows,
                    "query.renderAlone\t{dialect}\t{}\t{}\t{}\t{}\t{}\t{}\t{}",
                    n[INPUTS], n[IDENTICAL], n[CRASH], n[TAGGED], n[ALONE], n[DIFFERENT], n[SAME_SQL]
                );
            }
            (rows, different)
        })
        .unwrap()
        .join()
        .unwrap();
    eprint!(
        "[alone-differential] op\tdialect\tinputs\tidentical\tJava's JDK crash, the class's refusal\ttagged form, no \
         Java answer\tJava's go alone\tdifferent\tof them the same SQL text\n{}",
        rows.lines()
            .map(|l| format!("[alone-differential] {l}\n"))
            .collect::<String>()
    );
    for d in different.iter().take(SHOWN) {
        eprintln!("{d}");
    }
    if let Ok(dir) = std::env::var("LITE_DIALECT_COUNTS_OUT") {
        std::fs::write(format!("{dir}/alone-counts.tsv"), &rows).unwrap();
        std::fs::write(format!("{dir}/alone-different.txt"), different.join("\n")).unwrap();
    }
    assert!(!rows.is_empty(), "the oracles hold no query line");
    assert!(
        different.is_empty(),
        "{} statements that go alone differ from Java's",
        different.len()
    );
    if let Ok(counts) = std::env::var("LITE_ALONE_COUNTS") {
        let committed = std::fs::read_to_string(&counts).unwrap_or_else(|e| panic!("cannot read {counts}: {e}"));
        let committed: Vec<&str> = committed.lines().filter(|l| l.starts_with("query.renderAlone\t")).collect();
        assert_eq!(
            committed,
            rows.lines().collect::<Vec<_>>(),
            "the renderAlone counts are not the committed ones (tests/alone-counts.tsv)"
        );
    }
}
