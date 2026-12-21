**RECORD -- PARSER BENCH RECORD 2026-12-21 19:15:25; head bf71b4c33a1b4f8dc0afcf68d076ef5cc67d0fbd status-lines 0; machine Darwin 25.6.0 arm64; 12 performance cores; load average (1.38330078125, 2.62939453125, 4.18603515625)**

N threads = 12. `rust/java` below 1 is Rust ahead where lower is better (latency, memory), above 1 where higher is better (calls a second).

| class | door | metric | Java (warm) | Rust (native) | rust/java | verdict | through the hand-off |
|---|---|---|---:|---:|---:|---|---:|
| small | all | peak_rss_bytes | 1221787648 | 4554752 | 0.0037 | rust wins |  |
| small | first | cold_first_call_p50_ns | 7740583 | 25584 | 0.0033 | rust wins |  |
| small | first | cold_first_call_p95_ns | 10256417 | 48292 | 0.0047 | rust wins |  |
| small | first | cold_first_call_p99_ns | 10875917 | 54625 | 0.0050 | rust wins |  |
| small | first | cold_process_p50_ns | 36150125 | 2717583 | 0.0752 | rust wins |  |
| small | lambda | alloc_bytes_per_call | 51947.1 | 2524.1 | 0.0486 | rust wins |  |
| small | lambda | calls_per_s_1t | 822827.6 | 835713.2 | 1.0157 | rust wins |  |
| small | lambda | calls_per_s_Nt | 5757156.4 | 3405328.8 | 0.5915 | RUST LOSES |  |
| small | lambda | p50_ns | 1042 | 584 | 0.5605 | rust wins | 8792 |
| small | lambda | p95_ns | 2041 | 4166 | 2.0412 | RUST LOSES | 18542 |
| small | lambda | p99_ns | 3083 | 7167 | 2.3247 | RUST LOSES | 25125 |
| small | lambda | pass_ns | 977333 | 1010500 | 1.0339 | reported | 8055958 |
| small | lex | alloc_bytes_per_call | 49459.6 | 992 | 0.0201 | rust wins |  |
| small | lex | calls_per_s_1t | 1211838.2 | 4012859.7 | 3.3114 | rust wins |  |
| small | lex | calls_per_s_Nt | 7338442 | 28830500.7 | 3.9287 | rust wins |  |
| small | lex | p50_ns | 750 | 166 | 0.2213 | rust wins | 750 |
| small | lex | p95_ns | 1166 | 750 | 0.6432 | rust wins | 1167 |
| small | lex | p99_ns | 1500 | 1166 | 0.7773 | rust wins | 1542 |
| small | lex | pass_ns | 323000 | 103958 | 0.3219 | reported | 324625 |
| small | spec | alloc_bytes_per_call | 51352.6 | 2399.3 | 0.0467 | rust wins |  |
| small | spec | calls_per_s_1t | 819031.3 | 919341.2 | 1.1225 | rust wins |  |
| small | spec | calls_per_s_Nt | 5895111.8 | 4220418.4 | 0.7159 | RUST LOSES |  |
| small | spec | p50_ns | 1042 | 542 | 0.5202 | rust wins | 8875 |
| small | spec | p95_ns | 2000 | 4000 | 2.0000 | RUST LOSES | 19291 |
| small | spec | p99_ns | 2833 | 7334 | 2.5888 | RUST LOSES | 27458 |
| small | spec | pass_ns | 454458 | 432708 | 0.9521 | reported | 3833625 |
| medium | all | peak_rss_bytes | 802701312 | 15319040 | 0.0191 | rust wins |  |
| medium | first | cold_first_call_p50_ns | 22612208 | 167750 | 0.0074 | rust wins |  |
| medium | first | cold_first_call_p95_ns | 36947292 | 275792 | 0.0075 | rust wins |  |
| medium | first | cold_first_call_p99_ns | 37945875 | 314083 | 0.0083 | rust wins |  |
| medium | first | cold_process_p50_ns | 51591542 | 2905791 | 0.0563 | rust wins |  |
| medium | lex | alloc_bytes_per_call | 62375.5 | 33073.7 | 0.5302 | rust wins |  |
| medium | lex | calls_per_s_1t | 99348.1 | 59432.2 | 0.5982 | RUST LOSES |  |
| medium | lex | calls_per_s_Nt | 1110716.3 | 506689.5 | 0.4562 | RUST LOSES |  |
| medium | lex | p50_ns | 8791 | 14167 | 1.6115 | RUST LOSES | 8500 |
| medium | lex | p95_ns | 18750 | 33375 | 1.7800 | RUST LOSES | 18458 |
| medium | lex | p99_ns | 22375 | 42708 | 1.9087 | RUST LOSES | 21750 |
| medium | lex | pass_ns | 1961541 | 3340625 | 1.7031 | reported | 1889833 |
| medium | pmcd | alloc_bytes_per_call | 182206.4 | 117715.3 | 0.6461 | rust wins |  |
| medium | pmcd | calls_per_s_1t | 30298.2 | 16881 | 0.5572 | RUST LOSES |  |
| medium | pmcd | calls_per_s_Nt | 322267.3 | 100708.9 | 0.3125 | RUST LOSES |  |
| medium | pmcd | p50_ns | 30541 | 52458 | 1.7176 | RUST LOSES | 140333 |
| medium | pmcd | p95_ns | 62250 | 120625 | 1.9378 | RUST LOSES | 303000 |
| medium | pmcd | p99_ns | 84041 | 151875 | 1.8072 | RUST LOSES | 356292 |
| medium | pmcd | pass_ns | 19888167 | 35657625 | 1.7929 | reported | 93968375 |
| large | all | peak_rss_bytes | 2685009920 | 471646208 | 0.1757 | rust wins |  |
| large | first | cold_first_call_p50_ns | 42458291 | 2159834 | 0.0509 | rust wins |  |
| large | first | cold_first_call_p95_ns | 239189750 | 95119167 | 0.3977 | rust wins |  |
| large | first | cold_first_call_p99_ns | 355310000 | 172039125 | 0.4842 | rust wins |  |
| large | first | cold_process_p50_ns | 71667209 | 5444250 | 0.0760 | rust wins |  |
| large | lex | alloc_bytes_per_call | 5014869.8 | 7716028.5 | 1.5386 | RUST LOSES |  |
| large | lex | calls_per_s_1t | 607.5 | 478 | 0.7868 | RUST LOSES |  |
| large | lex | calls_per_s_Nt | 6331.5 | 4443.7 | 0.7018 | RUST LOSES |  |
| large | lex | p50_ns | 325875 | 437875 | 1.3437 | RUST LOSES | 329291 |
| large | lex | p95_ns | 8703583 | 10721958 | 1.2319 | RUST LOSES | 8493334 |
| large | lex | p99_ns | 23532916 | 32200166 | 1.3683 | RUST LOSES | 23436042 |
| large | lex | pass_ns | 65085750 | 83163834 | 1.2778 | reported | 64890167 |
| large | pmcd | alloc_bytes_per_call | 52672862.5 | 27579930.2 | 0.5236 | rust wins |  |
| large | pmcd | calls_per_s_1t | 153.3 | 92.9 | 0.6060 | RUST LOSES |  |
| large | pmcd | calls_per_s_Nt | 1031.2 | 783.8 | 0.7601 | RUST LOSES |  |
| large | pmcd | p50_ns | 910416 | 1764000 | 1.9376 | RUST LOSES | 5115709 |
| large | pmcd | p95_ns | 28089583 | 49181709 | 1.7509 | RUST LOSES | 105237125 |
| large | pmcd | p99_ns | 107354916 | 163671417 | 1.5246 | RUST LOSES | 379243208 |
| large | pmcd | pass_ns | 796417458 | 1312868666 | 1.6485 | reported | 3009414875 |
| refusal | block | p50_ns | 1583 | 834 | 0.5268 | reported |  |
| refusal | block | p95_ns | 2625 | 1125 | 0.4286 | reported |  |
| refusal | block | p99_ns | 3084 | 1208 | 0.3917 | reported |  |
| refusal | block | pass_ns | 5417 | 2792 | 0.5154 | reported |  |
| refusal | lambda | p50_ns | 1583 | 1291 | 0.8155 | reported |  |
| refusal | lambda | p95_ns | 2541 | 2334 | 0.9185 | reported |  |
| refusal | lambda | p99_ns | 2875 | 2417 | 0.8407 | reported |  |
| refusal | lambda | pass_ns | 22750 | 17792 | 0.7821 | reported |  |
| refusal | lex | p50_ns | 1250 | 1208 | 0.9664 | reported |  |
| refusal | lex | p95_ns | 5666 | 9209 | 1.6253 | reported |  |
| refusal | lex | p99_ns | 9917 | 19542 | 1.9706 | reported |  |
| refusal | lex | pass_ns | 381333 | 493583 | 1.2944 | reported |  |
| refusal | pmcd | p50_ns | 4042 | 3959 | 0.9795 | reported |  |
| refusal | pmcd | p95_ns | 19584 | 20333 | 1.0382 | reported |  |
| refusal | pmcd | p99_ns | 45459 | 67541 | 1.4858 | reported |  |
| refusal | pmcd | pass_ns | 3749500 | 4033458 | 1.0757 | reported |  |
| refusal | spec | p50_ns | 1542 | 1083 | 0.7023 | reported |  |
| refusal | spec | p95_ns | 2541 | 2000 | 0.7871 | reported |  |
| refusal | spec | p99_ns | 3000 | 2042 | 0.6807 | reported |  |
| refusal | spec | pass_ns | 13792 | 9667 | 0.7009 | reported |  |
| - | - | calibration_ns |  | 10749167 |  | reported |  |

Gated rows Rust loses: 27.
- small lambda calls_per_s_Nt: Java 5757156.4, Rust 3405328.8 (0.591)
- small lambda p95_ns: Java 2041, Rust 4166 (2.041)
- small lambda p99_ns: Java 3083, Rust 7167 (2.325)
- small spec calls_per_s_Nt: Java 5895111.8, Rust 4220418.4 (0.716)
- small spec p95_ns: Java 2000, Rust 4000 (2.000)
- small spec p99_ns: Java 2833, Rust 7334 (2.589)
- medium lex calls_per_s_1t: Java 99348.1, Rust 59432.2 (0.598)
- medium lex calls_per_s_Nt: Java 1110716.3, Rust 506689.5 (0.456)
- medium lex p50_ns: Java 8791, Rust 14167 (1.612)
- medium lex p95_ns: Java 18750, Rust 33375 (1.780)
- medium lex p99_ns: Java 22375, Rust 42708 (1.909)
- medium pmcd calls_per_s_1t: Java 30298.2, Rust 16881 (0.557)
- medium pmcd calls_per_s_Nt: Java 322267.3, Rust 100708.9 (0.313)
- medium pmcd p50_ns: Java 30541, Rust 52458 (1.718)
- medium pmcd p95_ns: Java 62250, Rust 120625 (1.938)
- medium pmcd p99_ns: Java 84041, Rust 151875 (1.807)
- large lex alloc_bytes_per_call: Java 5014869.8, Rust 7716028.5 (1.539)
- large lex calls_per_s_1t: Java 607.5, Rust 478 (0.787)
- large lex calls_per_s_Nt: Java 6331.5, Rust 4443.7 (0.702)
- large lex p50_ns: Java 325875, Rust 437875 (1.344)
- large lex p95_ns: Java 8703583, Rust 10721958 (1.232)
- large lex p99_ns: Java 23532916, Rust 32200166 (1.368)
- large pmcd calls_per_s_1t: Java 153.3, Rust 92.9 (0.606)
- large pmcd calls_per_s_Nt: Java 1031.2, Rust 783.8 (0.760)
- large pmcd p50_ns: Java 910416, Rust 1764000 (1.938)
- large pmcd p95_ns: Java 28089583, Rust 49181709 (1.751)
- large pmcd p99_ns: Java 107354916, Rust 163671417 (1.525)

```
PARSER BENCH RECORD 2026-12-21 19:15:25
head bf71b4c33a1b4f8dc0afcf68d076ef5cc67d0fbd status-lines 0
machine Darwin 25.6.0 arm64; 12 performance cores; load average (1.38330078125, 2.62939453125, 4.18603515625)
cpu Apple M4 Max; power Now drawing from 'AC Power'
length {'rounds': 3, 'measure_s': 10, 'seconds': 10, 'cold': 100, 'warm_cap_s': 60}; jvm flags ['-Xss512m', '-Xmx8g', '-XX:+UseG1GC', '-Duser.timezone=GMT']; rss passes {'small': 200, 'medium': 20, 'large': 2}
rust rustc 1.99.1 (58cf8f9c3 2026-10-13); cargo release profile (opt-level 3, panic unwind; Bazel's shipped library is opt-level 3 too: MODULE.bazel rust.toolchain)
rust binary /Users/cocobey73/Projects/legend-lite/.claude/worktrees/rust-port-phase0/rust/target/release/deps/parser_bench-8eb7894c6fab38ed
small.bin sha256 8d1efd5d269b0683ea5e6205a9e1da2da10ba9adca261bcf3da569862bfbce87
medium.bin sha256 b6f22fa5150e0ae372e9c7aa4d9d66904fbb5272733cb3ff119514de8e5c19f8
large.bin sha256 77550aabd7c50d461300482ab07f75a1409ffed89daebdbf05bc4180aeb57ec9
refusal.bin sha256 6de3b1c81a3f5d4235e9bf095f551af2dbc714bda1ff43ed09e13bef3e079c92
java jars by cquery of //core:parser, flag //core_rust:swap unset: 8 jars
jdk /Users/cocobey73/.local/graalvm/bazel-root/f070f5519c087d81641c074960507b6e/external/rules_java++toolchains+remotejdk25_macos_aarch64/bin/java
hand-off view: 3 overlay jars ahead of main's, library /Users/cocobey73/Projects/legend-lite/.claude/worktrees/rust-port-phase0/rust/target/release/liblite_ffi.dylib (cargo release)
# codesource com.legend.parser.PmcdParser core_libparser.jar [java]
# codesource com.legend.parser.SpecParser core_libparser.jar [java]
# codesource com.legend.lexer.Lexer core_liblexer.jar [java]
# jvm OpenJDK 64-Bit Server VM 25.0.4+7-LTS args [-Xss512m, -Xmx8g, -XX:+UseG1GC, -Duser.timezone=GMT] gc [G1 Young Generation, G1 Concurrent GC, G1 Old Generation] maxheap 8589934592 [java]
# codesource com.legend.parser.PmcdParser core_rust_libparser_doors.jar [handoff]
# codesource com.legend.parser.SpecParser core_rust_libparser_doors.jar [handoff]
# codesource com.legend.lexer.Lexer core_liblexer.jar [handoff]
# jvm OpenJDK 64-Bit Server VM 25.0.4+7-LTS args [-Xss512m, -Xmx8g, -XX:+UseG1GC, -Duser.timezone=GMT, -Dlegend.lite.library=/Users/cocobey73/Projects/legend-lite/.claude/worktrees/rust-port-phase0/rust/target/release/liblite_ffi.dylib] gc [G1 Young Generation, G1 Concurrent GC, G1 Old Generation] maxheap 8589934592 [handoff]
end 2026-12-21 19:36:46; load average (3.27001953125, 5.201171875, 4.9873046875)
```
