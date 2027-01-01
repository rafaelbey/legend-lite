// A REQUEST DEEPER THAN THE TAB'S STACK (the one-pass reader's follow-ups, 2026-12-16; the user's word on the
// follow-up, the same day: "Great let's do it"). A browser's stack cannot be raised, and a module that runs out of it
// is stopped by the browser's own error -- V8's and JavaScriptCore's a RangeError ("Maximum call stack size exceeded"),
// SpiderMonkey's an InternalError ("too much recursion") -- which no Java code in the module can catch, so it escaped
// the module's every export, the folded answer each promises (planner.Folded) with it: a rejected promise, where the
// server answers. The modules' glue (planner-answer.ts, the planner's; engine-module.ts, the engine module's) answers
// it instead as the server answers a StackOverflowError, byte for byte, and asks the same module the next request, as
// the server serves the next after one: the state a Java `finally` restores, which the browser's error skips, is the
// request's own (its compiler's stacks, built per request) but for RunScope's planning name, which only a session's
// statements read, and the modules send none. The test (test/out-of-stack.test.ts) asks again after overflows, a held
// model's among them.

/** The browser's words for a call that ran out of stack, in each engine (above). Only the message is read, never the
 *  error's type: no other error says either phrase, and a type's test costs bytes the grid's script has no room for
 *  (datacube/test/bundle-budget.test.ts). */
export const OUT_OF_STACK = /call stack|recursion/;

/** A StackOverflowError as the server words it: its type, then its message, which the JVM leaves null (the defect's
 *  `<type>: <message>` of LiteV1Api.refusal and of EngineEnvelope.answer). */
export const STACK_OVERFLOW = 'StackOverflowError: null';
