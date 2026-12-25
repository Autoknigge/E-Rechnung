package de.autoknigge.erechnung

/** Fahrzeug- und Maschinenhersteller: Schreibweise korrigieren und Vorschläge machen. */
object Makes {
    val list = listOf(
        "Abarth", "Alfa Romeo", "Alpina", "Aston Martin", "Audi", "Bentley", "BMW", "BYD", "Cadillac", "Chevrolet", "Chrysler", "Citroën", "Cupra",
        "Dacia", "Daewoo", "Daihatsu", "Dodge", "DS", "Ferrari", "Fiat", "Ford", "Genesis", "Honda", "Hyundai", "Infiniti", "Isuzu", "Iveco", "Jaguar",
        "Jeep", "Kia", "Lada", "Lamborghini", "Lancia", "Land Rover", "Lexus", "Lotus", "MAN", "Maserati", "Maybach", "Mazda", "McLaren", "Mercedes",
        "MG", "Mini", "Mitsubishi", "Nissan", "Opel", "Peugeot", "Polestar", "Porsche", "Renault", "Rolls-Royce", "Rover", "Saab", "Seat", "Škoda",
        "Smart", "SsangYong", "Subaru", "Suzuki", "Tesla", "Toyota", "Volkswagen", "Volvo", "VW",
        "Aprilia", "Ducati", "Harley-Davidson", "Kawasaki", "KTM", "Piaggio", "Triumph", "Vespa", "Yamaha",
        "Hymer", "Knaus", "Dethleffs", "Fendt", "Claas", "John Deere", "Deutz", "Linde", "Still", "Jungheinrich", "Piaggio", "Multicar", "Unimog"
    ).distinct().sorted()

    private fun key(s: String) = s.lowercase().replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("š", "s").replace("ë", "e").replace("ß", "ss").filter { it.isLetterOrDigit() }

    private fun dist(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i; for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length)
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        return d[a.length][b.length]
    }

    /** „tesla 3“ → „Tesla 3“, „merßedes c200“ → „Mercedes c200“. Unbekanntes bleibt unverändert, nur der erste Buchstabe wird groß. */
    fun fix(input: String): String {
        val t = input.trim().replace(Regex("""\s+"""), " ")
        if (t.isEmpty()) return ""
        val parts = t.split(" ")
        for (n in 2 downTo 1) {
            if (parts.size < n) continue
            val k = key(parts.take(n).joinToString(""))
            val exact = list.firstOrNull { key(it) == k }
            if (exact != null) return (listOf(exact) + parts.drop(n)).joinToString(" ")
        }
        val k = key(parts[0])
        if (k.length >= 3) {
            val limit = if (k.length <= 4) 1 else 2
            val best = list.filter { !it.contains(' ') }.map { it to dist(k, key(it)) }.filter { it.second <= limit }.minByOrNull { it.second }
            if (best != null) return (listOf(best.first) + parts.drop(1)).joinToString(" ")
        }
        return parts[0].replaceFirstChar { it.uppercase() } + (if (parts.size > 1) " " + parts.drop(1).joinToString(" ") else "")
    }
}
