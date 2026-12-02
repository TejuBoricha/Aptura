package org.aptura.player.core.invariants

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Method

/**
 * Verifies that every class and method rule in `app/src/main/baseline-prof.txt` matches compiled bytecode
 * (audit PERF-3). Without this check, renamed composables or signatures are silently dropped by `profgen`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BaselineProfileInvariantsTest {

    @Test
    fun baselineProfileRules_allMatchCompiledBytecode() {
        val profileFile = locateBaselineProfile()
        assertTrue("baseline-prof.txt must exist", profileFile.isFile)
        val lines = profileFile.readLines()
        val findings = validateBaselineProfileRules(lines, javaClass.classLoader!!)
        assertTrue(
            "Invalid baseline-prof.txt rules (profgen silently drops unmatched rules):\n${findings.joinToString("\n")}",
            findings.isEmpty()
        )
    }

    @Test
    fun validateBaselineProfileRules_failsLoudlyOnMissingClassOrMethod() {
        val bogusRules = listOf(
            "# comment",
            "Lorg/aptura/player/DoesNotExistClass;",
            "HSPLorg/aptura/player/MainActivity;->doesNotExistMethod(I)V"
        )
        val findings = validateBaselineProfileRules(bogusRules, javaClass.classLoader!!)
        assertEquals(2, findings.size)
        assertTrue(findings[0].contains("DoesNotExistClass"))
        assertTrue(findings[1].contains("doesNotExistMethod"))
    }

    private fun locateBaselineProfile(): File {
        val candidates = listOf(
            File("src/main/baseline-prof.txt"),
            File("app/src/main/baseline-prof.txt")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate baseline-prof.txt from ${File(".").absolutePath}")
    }

    companion object {
        private val METHOD_RULE = Regex("^[HSP]+L([^;]+);->([^(]+)(\\(.*\\).+)$")
        private val CLASS_RULE = Regex("^L([^;]+);$")

        fun validateBaselineProfileRules(lines: List<String>, classLoader: ClassLoader): List<String> {
            val findings = mutableListOf<String>()
            var ruleCount = 0
            lines.forEachIndexed { idx, raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                ruleCount++

                val methodMatch = METHOD_RULE.matchEntire(line)
                if (methodMatch != null) {
                    val className = methodMatch.groupValues[1].replace('/', '.')
                    val methodName = methodMatch.groupValues[2]
                    val descriptor = methodMatch.groupValues[3]
                    val clazz = loadClassOrNull(className, classLoader)
                    if (clazz == null) {
                        findings += "Line ${idx + 1}: missing class $className ($line)"
                        return@forEachIndexed
                    }
                    if (!hasMemberWithDescriptor(clazz, methodName, descriptor)) {
                        findings += "Line ${idx + 1}: missing member $className.$methodName$descriptor"
                    }
                    return@forEachIndexed
                }

                val classMatch = CLASS_RULE.matchEntire(line)
                if (classMatch != null) {
                    val className = classMatch.groupValues[1].replace('/', '.')
                    if (loadClassOrNull(className, classLoader) == null) {
                        findings += "Line ${idx + 1}: missing class $className ($line)"
                    }
                    return@forEachIndexed
                }

                findings += "Line ${idx + 1}: unrecognized baseline profile rule syntax: $line"
            }
            if (ruleCount == 0) {
                findings += "baseline-prof.txt contains zero rules"
            }
            return findings
        }

        private fun loadClassOrNull(name: String, loader: ClassLoader): Class<*>? =
            try {
                Class.forName(name, false, loader)
            } catch (_: Throwable) {
                null
            }

        private fun hasMemberWithDescriptor(clazz: Class<*>, name: String, expectedDescriptor: String): Boolean {
            if (name == "<init>") {
                return clazz.declaredConstructors.any { constructorDescriptor(it) == expectedDescriptor }
            }
            return clazz.declaredMethods.any { it.name == name && methodDescriptor(it) == expectedDescriptor }
        }

        private fun constructorDescriptor(ctor: Constructor<*>): String =
            "(${ctor.parameterTypes.joinToString("") { typeDescriptor(it) }})V"

        private fun methodDescriptor(method: Method): String =
            "(${method.parameterTypes.joinToString("") { typeDescriptor(it) }})${typeDescriptor(method.returnType)}"

        private fun typeDescriptor(type: Class<*>): String = when (type) {
            java.lang.Boolean.TYPE -> "Z"
            java.lang.Byte.TYPE -> "B"
            java.lang.Character.TYPE -> "C"
            java.lang.Short.TYPE -> "S"
            java.lang.Integer.TYPE -> "I"
            java.lang.Long.TYPE -> "J"
            java.lang.Float.TYPE -> "F"
            java.lang.Double.TYPE -> "D"
            java.lang.Void.TYPE -> "V"
            else -> if (type.isArray) type.name.replace('.', '/') else "L${type.name.replace('.', '/')};"
        }
    }
}
