package dev.staticvar.marrow.samples.words

fun main(args: Array<String>) {
    val text = args.firstOrNull() ?: "  Blood   says  héllo to  Kotlin 👋 "
    val count = Words.count(text)
    println("words: $count")
    if (count > 0) println("average bytes: ${Words.averageBytes(text)}")
    println("tidy: [${Words.tidy(text)}]")
}
