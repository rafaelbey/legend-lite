// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.reach;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;

/**
 * WHO REACHES A LAYER OF MAIN'S JAVA (the Rust port's gates, bar item 5: the parser's at stage G, step G5; SQL
 * generation's at stage S, step S2): a Java agent that sees every class of a {@link ReachLayer}'s packages
 * ({@code com.legend.parser.**} and {@code com.legend.lexer.**}; {@code com.legend.sql.dialect}) a JVM defines FROM
 * MAIN'S OWN JARS ({@code core/libparser.jar}, {@code core/liblexer.jar}; {@code core/libsql_dialect.jar}; never the
 * overlay's shadows of the same names, never a test's class in those packages), records the stack that loaded it, and
 * puts one call at the head of each of its methods and constructors that another class can call so that every entry
 * is recorded with the caller that is not itself the layer ({@link ReachLog}). Every layer is recorded, each by
 * itself (a class of one layer is an ordinary caller to another's), unless the argument names the layers
 * ({@code sql:DIRECTORY}: a run over the whole suite, where the other layer's Java answers and every entry costs a
 * stack walk): a reader takes the layer it asks about.
 *
 * <pre>
 *   -javaagent:reach_agent_deploy.jar[=[LAYERS:]DIRECTORY]
 * </pre>
 * With a directory, the JVM writes {@code reach-<pid>-<nanos>.tsv} there when it ends ({@link ReachLog#dump});
 * without, the record is only read in the process ({@link ReachLog#events}: //core_rust:parser_reach_guard_test,
 * :sql_reach_guard_test). Named twice on a command line (a run's {@code --jvmopt} beside a guard test's own flag), it
 * is installed once, records the layers either asks for and writes to the directory either names.
 * No class is changed in behaviour: the inserted call returns nothing and swallows nothing.
 */
public final class ReachAgent {

    private static final ClassDesc LOG = ClassDesc.of("com.legend.corerust.reach.ReachLog");
    private static final MethodTypeDesc ENTER = MethodTypeDesc.ofDescriptor("(Ljava/lang/String;)V");
    private static final MethodTypeDesc ENTER_ON = MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;Ljava/lang/String;)V");

    private ReachAgent() {
    }

    public static void premain(String arguments, Instrumentation instrumentation) {
        if (!ReachLog.start(arguments == null || arguments.isBlank() ? null : arguments)) {
            return;   // the second -javaagent of one JVM: the transformer is in already
        }
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain,
                    byte[] bytes) {
                ReachLayer layer = name == null || redefined != null ? null : ReachLayer.of(name);
                if (layer == null || !ReachLog.records(layer)) {
                    return null;
                }
                String jar = ReachLog.jarOf(domain);
                if (!layer.isMainsJar(jar)) {
                    return null;
                }
                try {
                    String className = name.replace('/', '.');
                    extended(layer, loader, bytes);
                    ReachLog.loaded(layer, className, jar);
                    return instrument(loader, className, bytes);
                } catch (Throwable t) {
                    ReachLog.failed(name, t);
                    return null;
                }
            }
        }, false);
    }

    /** Tells the record which classes outside the layer (and the JDK) this class of the layer extends, read from
     *  class FILES up the line: their frames between two of the layer's are the layer's own. */
    private static void extended(ReachLayer layer, ClassLoader loader, byte[] bytes) throws java.io.IOException {
        ClassLoader resources = loader == null ? ClassLoader.getSystemClassLoader() : loader;
        ClassModel model = ClassFile.of().parse(bytes);
        for (int depth = 0; depth < 32 && model.superclass().isPresent(); depth++) {
            String name = model.superclass().get().asInternalName();
            if (name.startsWith("java/") || name.startsWith("jdk/") || layer.holds(name)) {
                return;
            }
            ReachLog.extended(layer, name.replace('/', '.'));
            try (java.io.InputStream in = resources.getResourceAsStream(name + ".class")) {
                if (in == null) {
                    return;
                }
                model = ClassFile.of().parse(in.readAllBytes());
            }
        }
    }

    /** The class with {@code ReachLog.enter("<class>#<method><descriptor>")} first in every method that has code and
     *  is not private (a static initialiser excepted: the class's load says it). An INTERFACE's instance method with
     *  code -- a default -- gets {@code ReachLog.enterOn(this, "...")} instead: the record then says WHOSE object left
     *  the method to the interface (the receiver's class), which the stack does not. */
    static byte[] instrument(ClassLoader loader, String className, byte[] bytes) {
        ClassLoader resources = loader == null ? ClassLoader.getSystemClassLoader() : loader;
        // the frames are computed again; a type's ancestors are read from class FILES, never by loading a class
        ClassFile file = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                ClassHierarchyResolver.ofResourceParsing(resources).cached()));
        ClassModel model = file.parse(bytes);
        boolean isInterface = model.flags().has(java.lang.reflect.AccessFlag.INTERFACE);
        ClassTransform transform = (builder, element) -> {
            // a private method is only ever entered from its own class (or nest): the layer itself
            if (element instanceof MethodModel method && method.code().isPresent()
                    && !method.flags().has(java.lang.reflect.AccessFlag.PRIVATE)
                    && !method.methodName().equalsString("<clinit>")) {
                String tag = className + "#" + method.methodName().stringValue() + method.methodType().stringValue();
                // a default: slot 0 is the receiver, initialised (an interface has no constructor)
                boolean onReceiver = isInterface && !method.flags().has(java.lang.reflect.AccessFlag.STATIC);
                builder.transformMethod(method, MethodTransform.transformingCode(new CodeTransform() {
                    @Override
                    public void atStart(CodeBuilder code) {
                        if (onReceiver) {
                            code.aload(0);
                            code.ldc(tag);
                            code.invokestatic(LOG, "enterOn", ENTER_ON);
                        } else {
                            code.ldc(tag);
                            code.invokestatic(LOG, "enter", ENTER);
                        }
                    }

                    @Override
                    public void accept(CodeBuilder code, CodeElement e) {
                        code.with(e);
                    }
                }));
            } else {
                builder.with(element);
            }
        };
        return file.transformClass(model, transform);
    }
}
