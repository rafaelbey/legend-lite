package com.legend.duckdb;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.legend.testing.Runfile;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;

/**
 * THE BINDING'S OWN RULES (the serving path's step 8, 8c; the plan's D17, recommendation (i)). The binding sits outside
 * the product's judged jars, whose rule bans java.lang.invoke outright (core's REFLECTION_BANNED): a downcall's handle
 * is a {@code MethodHandle}. So it is held here, narrowly: no reflection and no class or member found by name; of
 * java.lang.invoke, the {@code MethodHandle} type alone, and of it {@code invokeExact} alone (a downcall's handle,
 * called with its exact signature); and its session classes take and give no handle and no foreign memory, so core
 * reaches DuckDB through methods and never touches either.
 */
class DuckBindingRulesTest {

    /** The binding's jar, as Bazel built it: its classes alone, never the test's. */
    private static final JavaClasses BINDING = imported();

    private static JavaClasses imported() {
        try (JarFile jar = new JarFile(Runfile.property("duckdb.binding.jar").toFile())) {
            return new ClassFileImporter().importJar(jar);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void theBindingIsNotEmpty() {
        if (!BINDING.containPackage("com.legend.duckdb") || BINDING.size() < 10) {
            throw new AssertionError("the binding's jar held " + BINDING.size() + " classes: the rules are not looking");
        }
    }

    @Test
    void noReflection() {
        ArchRule rule = noClasses()
                .should().dependOnClassesThat().resideInAPackage("java.lang.reflect..")
                .orShould().accessTargetWhere(new DescribedPredicate<JavaAccess<?>>(
                        "a reflective Class method (forName, getDeclared*, getMethod*, getField*, getConstructor*,"
                                + " newInstance, getRecordComponents)") {
                    @Override
                    public boolean test(JavaAccess<?> a) {
                        return a.getTargetOwner().isEquivalentTo(Class.class) && a.getName().matches(
                                "forName|getRecordComponents|getDeclared\\w*|getMethods?|getFields?"
                                        + "|getConstructors?|newInstance");
                    }
                })
                .as("the binding finds no class or member by name: DuckDB's functions are downcalls, by symbol");
        rule.check(BINDING);
    }

    @Test
    void ofJavaLangInvokeTheHandleAloneCalledExactly() {
        ArchRule rule = noClasses()
                .should().dependOnClassesThat(new DescribedPredicate<JavaClass>(
                        "a java.lang.invoke class other than MethodHandle") {
                    @Override
                    public boolean test(JavaClass c) {
                        return c.getPackageName().equals("java.lang.invoke")
                                && !c.isEquivalentTo(java.lang.invoke.MethodHandle.class);
                    }
                })
                .orShould().callMethodWhere(new DescribedPredicate<>("a MethodHandle method other than invokeExact") {
                    @Override
                    public boolean test(com.tngtech.archunit.core.domain.JavaMethodCall call) {
                        return call.getTargetOwner().isEquivalentTo(java.lang.invoke.MethodHandle.class)
                                && !call.getName().equals("invokeExact");
                    }
                })
                .as("a downcall's handle, called by invokeExact: no Lookup, no bound or adapted handle, no invoke");
        rule.check(BINDING);
    }

    @Test
    void theSessionClassesTakeAndGiveNoHandleAndNoMemory() {
        ArchRule rule = noMethods()
                .that().arePublic()
                .and().areDeclaredInClassesThat().haveSimpleNameNotEndingWith("Duck")
                .should(new com.tngtech.archunit.lang.ArchCondition<com.tngtech.archunit.core.domain.JavaMethod>(
                        "take or give a handle or foreign memory") {
                    @Override
                    public void check(com.tngtech.archunit.core.domain.JavaMethod m,
                            com.tngtech.archunit.lang.ConditionEvents events) {
                        boolean foreign = m.getRawReturnType().getPackageName().startsWith("java.lang.foreign")
                                || m.getRawReturnType().getPackageName().equals("java.lang.invoke")
                                || m.getRawParameterTypes().stream().anyMatch(t ->
                                        t.getPackageName().startsWith("java.lang.foreign")
                                                || t.getPackageName().equals("java.lang.invoke"));
                        if (foreign) {
                            events.add(com.tngtech.archunit.lang.SimpleConditionEvent.satisfied(m,
                                    m.getFullName() + " takes or gives a handle or foreign memory"));
                        }
                    }
                })
                .as("the session API (DuckDatabase, DuckConnection, DuckStatement, DuckResult, DuckChunk, DuckVector,"
                        + " DuckType) is methods over Java values: core calls no handle and holds no memory");
        rule.check(BINDING);
    }
}
