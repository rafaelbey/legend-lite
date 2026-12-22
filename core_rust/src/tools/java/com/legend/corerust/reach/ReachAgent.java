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
 * WHO REACHES MAIN'S PARSER LAYER (the Rust port's stage G, step G5, bar item 5): a Java agent that sees every class
 * of {@code com.legend.parser.**} and {@code com.legend.lexer.**} a JVM defines FROM MAIN'S OWN JARS
 * ({@code core/libparser.jar}, {@code core/liblexer.jar}; never the overlay's shadows of the same names, never a
 * test's class in those packages), records the stack that loaded it, and puts one call at the head of each of its
 * methods and constructors that another class can call so that every entry is recorded with the caller that is not itself the layer
 * ({@link ReachLog}).
 *
 * <pre>
 *   -javaagent:reach_agent_deploy.jar[=DIRECTORY]
 * </pre>
 * With a directory, the JVM writes {@code reach-<pid>-<nanos>.tsv} there when it ends ({@link ReachLog#dump});
 * without, the record is only read in the process ({@link ReachLog#events}: //core_rust:parser_reach_guard_test).
 * No class is changed in behaviour: the inserted call returns nothing and swallows nothing.
 */
public final class ReachAgent {

    private static final ClassDesc LOG = ClassDesc.of("com.legend.corerust.reach.ReachLog");
    private static final MethodTypeDesc ENTER = MethodTypeDesc.ofDescriptor("(Ljava/lang/String;)V");

    private ReachAgent() {
    }

    public static void premain(String arguments, Instrumentation instrumentation) {
        ReachLog.start(arguments == null || arguments.isBlank() ? null : arguments);
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain,
                    byte[] bytes) {
                if (name == null || redefined != null || !ReachLog.inLayerPackages(name)) {
                    return null;
                }
                String jar = ReachLog.jarOf(domain);
                if (!ReachLog.isMainsLayerJar(jar)) {
                    return null;
                }
                try {
                    String className = name.replace('/', '.');
                    ReachLog.loaded(className, jar);
                    return instrument(loader, className, bytes);
                } catch (Throwable t) {
                    ReachLog.failed(name, t);
                    return null;
                }
            }
        }, false);
    }

    /** The class with {@code ReachLog.enter("<class>#<method><descriptor>")} first in every method that has code and
     *  is not private (a static initialiser excepted: the class's load says it). */
    static byte[] instrument(ClassLoader loader, String className, byte[] bytes) {
        ClassLoader resources = loader == null ? ClassLoader.getSystemClassLoader() : loader;
        // the frames are computed again; a type's ancestors are read from class FILES, never by loading a class
        ClassFile file = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                ClassHierarchyResolver.ofResourceParsing(resources).cached()));
        ClassModel model = file.parse(bytes);
        ClassTransform transform = (builder, element) -> {
            // a private method is only ever entered from its own class (or nest): the layer itself
            if (element instanceof MethodModel method && method.code().isPresent()
                    && !method.flags().has(java.lang.reflect.AccessFlag.PRIVATE)
                    && !method.methodName().equalsString("<clinit>")) {
                String tag = className + "#" + method.methodName().stringValue() + method.methodType().stringValue();
                builder.transformMethod(method, MethodTransform.transformingCode(new CodeTransform() {
                    @Override
                    public void atStart(CodeBuilder code) {
                        code.ldc(tag);
                        code.invokestatic(LOG, "enter", ENTER);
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
