package de.pierelucas.openjobnet.postal

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
data class Address(
    val company: String = "", val department: String = "", val street: String = "",
    val zip: String = "", val city: String = "", val confirmed: Boolean = false,
) {
    val lines get() = listOf(company, department, street, "$zip $city").filter(String::isNotBlank)
    val valid get() = company.isNotBlank() && street.isNotBlank() && city.isNotBlank() &&
        zip.matches(Regex("[0-9]{5}")) && lines.all { it.length <= 60 && it.none(Char::isISOControl) }
}

@Serializable
data class PrintOptions(val color: Boolean = false, val duplex: Boolean = false, val c4: Boolean = false) {
    val label get() = listOf(if (color) "Farbe" else "Schwarzweiß", if (duplex) "Beidseitig" else "Einseitig",
        if (c4) "C4" else "Automatik").joinToString(" · ")
}

@Serializable
data class Order(
    val reference: String, val account: String, val test: Boolean, val pages: Int,
    val cents: Int, val created: Long, val id: Long? = null, val status: String = "unknown",
) {
    val label get() = when (status) {
        "done" -> "Verarbeitet"
        "draft" -> "Im Warenkorb"
        "queue" -> "In Bearbeitung"
        "hold" -> "Angehalten"
        "canceled" -> "Storniert"
        else -> "Auftrag unklar"
    }
    fun cancellable(now: Long) = id != null && status in listOf("queue", "hold", "draft") &&
        now - created in 0 until 900_000L
}

@Serializable
data class Postal(
    val enabled: Boolean = false, val address: Address = Address(), val options: PrintOptions = PrintOptions(),
    val order: Order? = null,
) {
    val locked get() = order != null && order.status != "canceled"
    val summary get() = order?.let {
        (if (it.test) "Test · " else "") + it.label + " · ${it.pages} S. · " + euro(it.cents)
    } ?: if (address.confirmed && address.valid) address.company else "Adresse prüfen"
}

fun euro(cents: Int) = String.format(Locale.GERMANY, "%d,%02d €", cents / 100, cents % 100)

class Credentials(val user: String, val key: String, val test: Boolean) {
    val configured get() = user.isNotBlank() && key.isNotBlank()
}

// Only suggest a complete, unambiguous German street address. Never infer it from the job location.
fun suggestedAddress(description: String, company: String): Address? {
    val pattern = Regex("""(?im)^[ \t]*([\p{L} .'-]{2,45}\s+\d{1,5}[a-z]?)[, \t]*\r?\n[ \t]*(\d{5})[ \t]+([\p{L} .'-]{2,45})[ \t]*$""")
    val match = pattern.findAll(description).singleOrNull() ?: return null
    val (street, zip, city) = match.destructured
    return Address(company, street = street.trim(), zip = zip, city = city.trim()).takeIf { it.valid }
}
