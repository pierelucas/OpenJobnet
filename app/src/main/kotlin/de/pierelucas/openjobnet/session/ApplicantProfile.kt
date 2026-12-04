package de.pierelucas.openjobnet.session

data class ApplicantProfile(
    val name: String,
    val street: String,
    val zip: String,
    val city: String,
    val phone: String,
    val email: String,
    val profileText: String,
    /** Earliest start, free text. Blank = not mentioned in letters. */
    val availability: String = "",
    /** Salary expectation, free text. Only used when the job ad asks for it. */
    val salary: String = "",
) {
    val addressLine: String get() = listOf(zip, city).filter { it.isNotBlank() }.joinToString(" ")
    val hasAddress: Boolean get() = name.isNotBlank() && street.isNotBlank() &&
        zip.isNotBlank() && city.isNotBlank()
}

fun SettingsStore.profile(): ApplicantProfile = ApplicantProfile(
    name = fullName,
    street = street,
    zip = zip,
    city = city,
    phone = phone,
    email = email,
    profileText = profileText,
    availability = availability,
    salary = salary,
)
