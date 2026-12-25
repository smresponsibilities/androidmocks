package com.androidmocks.studio.util

import java.math.BigDecimal

/**
 * Strict, bounded JSON parser for small self-authored documents. Pure JVM; labels parameterize the
 * error messages (for example "GLB JSON" or "Archive manifest JSON"). Depth, value count and string
 * length are bounded so hostile input cannot exhaust memory or the stack.
 */
class StrictJsonParser(
    private val input: String,
    private val label: String,
    private val maxDepth: Int,
    private val maxValueCount: Int,
    private val maxStringChars: Int,
) {
    private var index = 0
    private var values = 0

    fun parse(): Any? {
        val value = parseValue(0)
        skipWhitespace()
        require(index == input.length) { "Unexpected content after $label." }
        return value
    }

    private fun parseValue(depth: Int): Any? {
        require(depth <= maxDepth) { "$label is nested too deeply." }
        require(++values <= maxValueCount) { "$label contains too many values." }
        skipWhitespace()
        require(index < input.length) { "Unexpected end of $label." }
        return when (input[index]) {
            '{' -> parseObject(depth + 1)
            '[' -> parseArray(depth + 1)
            '"' -> parseString()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Invalid $label value at character $index.")
        }
    }

    private fun parseObject(depth: Int): Map<String, Any?> {
        index++
        skipWhitespace()
        val result = linkedMapOf<String, Any?>()
        if (take('}')) return result
        while (true) {
            skipWhitespace()
            require(index < input.length && input[index] == '"') { "$label object keys must be strings." }
            val key = parseString()
            require(key !in result) { "Duplicate $label field '$key'." }
            skipWhitespace()
            require(take(':')) { "Expected ':' in $label object." }
            result[key] = parseValue(depth)
            skipWhitespace()
            if (take('}')) return result
            require(take(',')) { "Expected ',' in $label object." }
        }
    }

    private fun parseArray(depth: Int): List<Any?> {
        index++
        skipWhitespace()
        val result = mutableListOf<Any?>()
        if (take(']')) return result
        while (true) {
            result += parseValue(depth)
            skipWhitespace()
            if (take(']')) return result
            require(take(',')) { "Expected ',' in $label array." }
        }
    }

    private fun parseString(): String {
        require(take('"')) { "Expected a quoted $label string." }
        val result = StringBuilder()
        while (index < input.length) {
            val char = input[index++]
            when {
                char == '"' -> {
                    require(result.length <= maxStringChars) { "$label string is too long." }
                    return result.toString()
                }
                char == '\\' -> {
                    require(index < input.length) { "Incomplete $label escape." }
                    when (val escaped = input[index++]) {
                        '"', '\\', '/' -> result.append(escaped)
                        'b' -> result.append('\b')
                        'f' -> result.append('\u000C')
                        'n' -> result.append('\n')
                        'r' -> result.append('\r')
                        't' -> result.append('\t')
                        'u' -> {
                            require(index + 4 <= input.length) { "Incomplete Unicode escape in $label." }
                            val code = input.substring(index, index + 4).toIntOrNull(16)
                                ?: throw IllegalArgumentException("Invalid Unicode escape in $label.")
                            result.append(code.toChar())
                            index += 4
                        }
                        else -> throw IllegalArgumentException("Invalid escape in $label.")
                    }
                }
                char.code < 0x20 -> throw IllegalArgumentException("Control character in $label string.")
                else -> result.append(char)
            }
            require(result.length <= maxStringChars) { "$label string is too long." }
        }
        throw IllegalArgumentException("Unterminated $label string.")
    }

    private fun parseNumber(): BigDecimal {
        val start = index
        if (input[index] == '-') index++
        require(index < input.length) { "Invalid $label number." }
        if (input[index] == '0') {
            index++
        } else {
            require(input[index] in '1'..'9') { "Invalid $label number." }
            while (index < input.length && input[index].isDigit()) index++
        }
        if (index < input.length && input[index] == '.') {
            index++
            val fractionStart = index
            while (index < input.length && input[index].isDigit()) index++
            require(index > fractionStart) { "Invalid $label fraction." }
        }
        if (index < input.length && input[index] in "eE") {
            index++
            if (index < input.length && input[index] in "+-") index++
            val exponentStart = index
            while (index < input.length && input[index].isDigit()) index++
            require(index > exponentStart) { "Invalid $label exponent." }
        }
        require(index - start <= 128) { "$label number is too long." }
        return input.substring(start, index).toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Invalid $label number.")
    }

    private fun <T> literal(text: String, value: T): T {
        require(input.startsWith(text, index)) { "Invalid $label literal." }
        index += text.length
        return value
    }

    private fun take(char: Char): Boolean {
        if (index >= input.length || input[index] != char) return false
        index++
        return true
    }

    private fun skipWhitespace() {
        while (index < input.length && input[index] in " \n\r\t") index++
    }
}
