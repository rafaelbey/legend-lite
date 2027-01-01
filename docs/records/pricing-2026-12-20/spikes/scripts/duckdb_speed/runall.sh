#!/bin/bash
# Every number of the README's tables, one run after another. usage: runall.sh <python> [part]
cd "$(dirname "$0")"; P=${1:-python3}
case "${2:-all}" in
  european|all) $P bench.py monte_carlo eu_lite,eu_better,eu_as_table,eu_unguarded,eu_shared,eu_hand,eu_blocks 1,4 9 ;;&
  asian|all) $P bench.py monte_carlo as_lite,as_better,as_as_table,as_shared,as_no_window,as_lists,as_hand,as_blocks 1,4 3 ;;&
  puts|all) $P bench.py trees put_lite,put_better,put_better_rows,put_levels,put_band_10x8,put_list,put_10x10,put_10x10_join,put_10x5_once 1,4 3 ;;&
  swaptions|all) $P bench.py trees swaption_lite,swaption_layers_once 1,4 1; $P bench.py trees swaption_better,swaption_better_rows,swaption_cut_11x5,swaption_2x1,swaption_10x5 1,4 3 ;;&
  options|all) $P bench.py options lite,better,better_erf_once,row_test,grouped,not_stored,no_window,per_day,split 1,4 4 ;;&
  swaps|all) $P bench.py swaps lite,better,by_day,hand 1,4 4; $P bench.py swaps deltas_lite,deltas_better,deltas_hand 1,4 2 ;;&
  scenarios|all) $P bench.py swaps scenarios_lite,scenarios_better,scenarios_1,scenarios_15,scenarios_30 1,4 1; $P bench.py swaps whole_better,whole_15 1,4 2; $P slices.py 4 ;;&
  mixed|all) $P bench.py swaps mixed_lite,mixed_better,mixed_hand 1,4 3; $P bench.py swaps mixed_deltas_lite,mixed_deltas_better,mixed_deltas_hand 4 2
    $P bench.py swaps mixed_scenarios_lite,mixed_scenarios_better,mixed_scenarios_15 4 1; $P bench.py swaps_roll hand,roll,mixed_hand,mixed_roll 1,4 2 ;;&
  stored|all) for book in swaps mixed_swaps; do $P stored.py days $book; $P stored.py book $book; done; $P stored.py days swaps 1; $P stored.py old swaps ;;
esac
