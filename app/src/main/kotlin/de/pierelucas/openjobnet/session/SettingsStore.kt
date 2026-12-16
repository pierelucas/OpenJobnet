package de.pierelucas.openjobnet.session

import android.content.Context
import androidx.core.content.edit
import de.pierelucas.openjobnet.local.SendLimits

enum class ThemeMode { System, Light, Dark }

enum class Accent { Green, Blue }

/**
 * PDF layouts of the cover letter. The enum names are stored in the settings, so the five
 * original names stay: [ModernBar] is now "Modern", [ModernCenter] is now "Klassisch".
 * [serif] is the typeface a layout uses when the font setting is "Automatisch".
 */
enum class LetterTemplate(val label: String, val hint: String, val serif: Boolean = false) {
    DinB(
        "DIN 5008 Form B",
        "Tiefgestelltes Anschriftfeld (45 mm), Informationsblock, Falz- und Lochmarken. Passt in DL- und C6/5-Fenster.",
    ),
    DinA(
        "DIN 5008 Form A",
        "Hochgestelltes Anschriftfeld (27 mm), kleiner Briefkopf, mehr Platz für den Text. Passt in DL- und C6/5-Fenster.",
    ),
    ModernBar("Modern", "Heller Kopfbereich in der Akzentfarbe mit Name und Kontakt, Adressfeld wie bei Fensterumschlägen."),
    ModernCenter("Klassisch", "Zentrierter Briefkopf mit Serifenschrift und feiner Linie.", serif = true),
    Minimal("Minimal", "Kleiner Absender oben links, keine Linien, viel Weißraum."),
    Sidebar(
        "Seitenleiste",
        "Spalte links mit Foto (falls unter Dokumente als Bewerbungsfoto vorhanden), Name und Kontaktdaten. Nicht für Fensterumschläge.",
    ),
    Compact("Kompakt", "Schmale Ränder und einzeiliger Kopf für lange Anschreiben."),
    ;

    companion object {
        /** Old values were Standard / FormB / Compact. */
        fun fromLegacy(value: String?): LetterTemplate = when (value) {
            "Standard" -> DinB
            "FormB" -> DinA
            "Compact" -> Compact
            else -> DinB
        }

        /** [stored] is the current key, [legacy] the pre-template "din_layout" key. Unknown values: Form B. */
        fun parse(stored: String?, legacy: String?): LetterTemplate =
            if (stored != null) {
                entries.firstOrNull { it.name == stored } ?: DinB
            } else {
                fromLegacy(legacy)
            }
    }
}

/** Small accent palette for the own designs. [rgb] is 0xRRGGBB. Graphit is the default and looks like the old grey. */
enum class LetterAccent(val label: String, val rgb: Int) {
    Graphite("Graphit", 0x2B2F33),
    Blue("Blau", 0x1F4E8C),
    Green("Grün", 0x2E6B4F),
    Bordeaux("Bordeaux", 0x7A1F36),
    Teal("Petrol", 0x0F6B73),
    ;

    companion object {
        fun parse(value: String?): LetterAccent = entries.firstOrNull { it.name == value } ?: Graphite
    }
}

/**
 * Typeface of the PDF. Only fonts that ship with Android are used (Roboto and Noto Serif,
 * both under open licences), nothing is embedded from outside.
 */
enum class LetterFont(val label: String) {
    Auto("Automatisch"),
    Sans("Serifenlos"),
    Serif("Serif"),
    ;

    companion object {
        fun parse(value: String?): LetterFont = entries.firstOrNull { it.name == value } ?: Auto
    }
}

/** Everything the PDF renderer needs to know about the look. Defaults equal "nothing chosen yet". */
data class PdfStyle(
    val template: LetterTemplate = LetterTemplate.DinB,
    val accent: LetterAccent = LetterAccent.Graphite,
    val font: LetterFont = LetterFont.Auto,
) {
    val useSerif: Boolean
        get() = when (font) {
            LetterFont.Auto -> template.serif
            LetterFont.Sans -> false
            LetterFont.Serif -> true
        }
}

enum class SmtpSecurity { Ssl, StartTls, None }

/**
 * Letter variants. The enum names are stored in drafts and settings, so [Standard], [Formal]
 * and [Short] keep their names. Older drafts may still say "Personal": [parse] maps it to [Standard].
 */
enum class WritingStyle(
    val label: String,
    val hint: String,
    /** Instruction for the LLM prompt. */
    val directive: String,
    /** Upper bound for the letter body in the LLM prompt (one page). */
    val letterWords: Int,
    /** Formal salutation ("Sehr geehrte ...") or the short one ("Guten Tag ..."). */
    val casualSalutation: Boolean = false,
) {
    Standard(
        "Standard",
        "Ausgewogen: freundlich, sachlich, eine Seite",
        "Ausgewogener, freundlicher und sachlicher Ton. Vier kurze Absätze.",
        280,
    ),
    Formal(
        "Sachlich-förmlich",
        "Für Verwaltung, Träger und große Betriebe",
        "Besonders sachlich und förmlich, ohne Umgangssprache, ohne Ausrufezeichen, klare Satzbauten.",
        300,
    ),
    Short(
        "Kurz & modern",
        "Wenige Sätze, direkte Ansprache",
        "Kurz und direkt: drei kurze Absätze, kein Schachtelsatz, keine Floskeln.",
        150,
        casualSalutation = true,
    ),
    Career(
        "Quereinstieg",
        "Wechsel aus einem anderen Berufsfeld",
        "Die Person kommt aus einem anderen Berufsfeld. Erkläre knapp den Wechsel und nenne nur Stärken aus den " +
            "gelieferten Angaben, die sich auf die neue Stelle übertragen lassen. Keine erfundenen Stationen.",
        300,
    ),
    Training(
        "Ausbildung",
        "Bewerbung um einen Ausbildungsplatz",
        "Bewerbung um einen Ausbildungsplatz: Lernbereitschaft und Motivation für den Beruf, Probetag oder Praktikum " +
            "als Angebot. Nur Angaben aus dem Profil, keine erfundenen Noten oder Praktika.",
        250,
    ),
    Helper(
        "Aushilfe / Minijob",
        "Helferstelle, Aushilfe oder Minijob: kurz und praktisch",
        "Kurz, freundlich und praktisch für eine Helfer-, Aushilfs- oder Minijob-Stelle. Verfügbarkeit und " +
            "Erreichbarkeit stehen im Vordergrund.",
        130,
        casualSalutation = true,
    ),
    ;

    companion object {
        fun parse(name: String?): WritingStyle = when (name) {
            null, "", "Personal" -> Standard
            else -> entries.firstOrNull { it.name == name } ?: Standard
        }
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var themeMode: ThemeMode
        get() = runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null) ?: "") }
            .getOrDefault(ThemeMode.System)
        set(value) = prefs.edit { putString(KEY_THEME, value.name) }

    var accent: Accent
        get() = runCatching { Accent.valueOf(prefs.getString(KEY_ACCENT, null) ?: "") }
            .getOrDefault(Accent.Green)
        set(value) = prefs.edit { putString(KEY_ACCENT, value.name) }

    var letterTemplate: LetterTemplate
        get() {
            val stored = prefs.getString(KEY_TEMPLATE, null)
            val legacy = prefs.getString(KEY_DIN_LEGACY, null)
            val parsed = LetterTemplate.parse(stored, legacy)
            if (stored == null) prefs.edit { putString(KEY_TEMPLATE, parsed.name) }
            return parsed
        }
        set(value) = prefs.edit { putString(KEY_TEMPLATE, value.name) }

    var letterAccent: LetterAccent
        get() = LetterAccent.parse(prefs.getString(KEY_PDF_ACCENT, null))
        set(value) = prefs.edit { putString(KEY_PDF_ACCENT, value.name) }

    var letterFont: LetterFont
        get() = LetterFont.parse(prefs.getString(KEY_PDF_FONT, null))
        set(value) = prefs.edit { putString(KEY_PDF_FONT, value.name) }

    fun pdfStyle(): PdfStyle = PdfStyle(letterTemplate, letterAccent, letterFont)

    /** null = automatic (by job type, otherwise Standard). */
    var defaultStyle: WritingStyle?
        get() = prefs.getString(KEY_STYLE, null)?.takeIf { it != "Auto" }
            ?.let { WritingStyle.parse(it) }
        set(value) = prefs.edit { putString(KEY_STYLE, value?.name ?: "Auto") }

    var fullName: String
        get() = prefs.getString(KEY_NAME, "") ?: ""
        set(value) = prefs.edit { putString(KEY_NAME, value.trim()) }

    var street: String
        get() = prefs.getString(KEY_STREET, "") ?: ""
        set(value) = prefs.edit { putString(KEY_STREET, value.trim()) }

    var zip: String
        get() = prefs.getString(KEY_ZIP, "") ?: ""
        set(value) = prefs.edit { putString(KEY_ZIP, value.trim()) }

    var city: String
        get() = prefs.getString(KEY_CITY, "") ?: ""
        set(value) = prefs.edit { putString(KEY_CITY, value.trim()) }

    var contactPrivacy: ContactPrivacy
        get() = ContactPrivacy(prefs.getBoolean("hide_phone", false), prefs.getBoolean("hide_email", false))
        set(value) = prefs.edit {
            putBoolean("hide_phone", value.hidePhone)
            putBoolean("hide_email", value.hideEmail)
        }

    var phone: String
        get() = prefs.getString(KEY_PHONE, "") ?: ""
        set(value) = prefs.edit { putString(KEY_PHONE, value.trim()) }

    var email: String
        get() = prefs.getString(KEY_EMAIL, "") ?: ""
        set(value) = prefs.edit { putString(KEY_EMAIL, value.trim()) }

    /** Free-text qualifications used in prompts and fallback letters. */
    var profileText: String
        get() = prefs.getString(KEY_PROFILE, "") ?: ""
        set(value) = prefs.edit { putString(KEY_PROFILE, value.trim()) }

    /** Earliest start, free text ("ab sofort", "01.03.2027"). Used in letters when set. */
    var availability: String
        get() = prefs.getString(KEY_AVAILABILITY, "") ?: ""
        set(value) = prefs.edit { putString(KEY_AVAILABILITY, value.trim()) }

    /** Salary expectation, free text. Only used when the job ad asks for it. */
    var salary: String
        get() = prefs.getString(KEY_SALARY, "") ?: ""
        set(value) = prefs.edit { putString(KEY_SALARY, value.trim()) }

    var llmEnabled: Boolean
        get() = prefs.getBoolean(KEY_LLM_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_LLM_ENABLED, value) }

    var llmBaseUrl: String
        get() = prefs.getString(KEY_LLM_URL, "https://api.openai.com/v1") ?: ""
        set(value) = prefs.edit { putString(KEY_LLM_URL, value.trim().trimEnd('/')) }

    var llmModel: String
        get() = prefs.getString(KEY_LLM_MODEL, "") ?: ""
        set(value) = prefs.edit { putString(KEY_LLM_MODEL, value.trim()) }

    var llmProvider: String
        get() = prefs.getString(KEY_LLM_PROVIDER, "openai") ?: "openai"
        set(value) = prefs.edit { putString(KEY_LLM_PROVIDER, value) }

    /** API language sent to Jobnet (de/en). */
    var language: String
        get() = prefs.getString(KEY_LANGUAGE, "de") ?: "de"
        set(value) = prefs.edit { putString(KEY_LANGUAGE, value) }

    var notificationSound: Boolean
        get() = prefs.getBoolean(KEY_SOUND, true)
        set(value) = prefs.edit { putBoolean(KEY_SOUND, value) }

    var notificationVibration: Boolean
        get() = prefs.getBoolean(KEY_VIBRATION, true)
        set(value) = prefs.edit { putBoolean(KEY_VIBRATION, value) }

    var smtpHost: String
        get() = prefs.getString(KEY_SMTP_HOST, "") ?: ""
        set(value) = prefs.edit { putString(KEY_SMTP_HOST, value.trim()) }

    var smtpPort: Int
        get() = prefs.getInt(KEY_SMTP_PORT, 587)
        set(value) = prefs.edit { putInt(KEY_SMTP_PORT, value) }

    /** Seconds between two mails of a batch send. Invalid stored values fall back to the default. */
    var sendGapSeconds: Int
        get() = SendLimits.gapOrDefault(prefs.getInt(KEY_SEND_GAP, SendLimits.DEFAULT_GAP_SECONDS))
        set(value) = prefs.edit { putInt(KEY_SEND_GAP, SendLimits.gapOrDefault(value)) }

    /** Maximum number of mails per batch run. */
    var sendMaxPerRun: Int
        get() = SendLimits.maxOrDefault(prefs.getInt(KEY_SEND_MAX, SendLimits.DEFAULT_MAX_PER_RUN))
        set(value) = prefs.edit { putInt(KEY_SEND_MAX, SendLimits.maxOrDefault(value)) }

    var smtpSecurity: SmtpSecurity
        get() = runCatching { SmtpSecurity.valueOf(prefs.getString(KEY_SMTP_SEC, null) ?: "") }
            .getOrDefault(SmtpSecurity.StartTls)
        set(value) = prefs.edit { putString(KEY_SMTP_SEC, value.name) }

    var smtpUser: String
        get() = prefs.getString(KEY_SMTP_USER, "") ?: ""
        set(value) = prefs.edit { putString(KEY_SMTP_USER, value.trim()) }

    var smtpFromName: String
        get() = prefs.getString(KEY_FROM_NAME, "") ?: ""
        set(value) = prefs.edit { putString(KEY_FROM_NAME, value.trim()) }

    var smtpFromEmail: String
        get() = prefs.getString(KEY_FROM_EMAIL, "") ?: ""
        set(value) = prefs.edit { putString(KEY_FROM_EMAIL, value.trim()) }

    /** Ordered selection for one-click and apply-to-all. "jobnet-cv" is the synthetic CV. */
    var defaultAttachmentIds: List<String>
        get() {
            val stored = prefs.getString(KEY_ATTACHMENTS, null)
            if (stored != null) return stored.split('\n').filter { it.isNotBlank() }
            val legacyCv = if (prefs.getBoolean(KEY_ATTACH_CV, true)) legacyActiveCvId else ""
            val migrated = listOfNotNull(legacyCv.takeIf { it.isNotBlank() })
            prefs.edit { putString(KEY_ATTACHMENTS, migrated.joinToString("\n")) }
            return migrated
        }
        set(value) = prefs.edit { putString(KEY_ATTACHMENTS, value.joinToString("\n")) }

    /** Only for migrating the old single-CV setting. */
    val legacyActiveCvId: String
        get() = prefs.getString(KEY_ACTIVE_CV, "") ?: ""

    companion object {
        private const val FILE = "openjobnet_settings"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_ACCENT = "accent"
        private const val KEY_TEMPLATE = "letter_template"
        private const val KEY_PDF_ACCENT = "letter_pdf_accent"
        private const val KEY_PDF_FONT = "letter_pdf_font"
        private const val KEY_DIN_LEGACY = "din_layout"
        private const val KEY_NAME = "profile_name"
        private const val KEY_STREET = "profile_street"
        private const val KEY_ZIP = "profile_zip"
        private const val KEY_CITY = "profile_city"
        private const val KEY_PHONE = "profile_phone"
        private const val KEY_EMAIL = "profile_email"
        private const val KEY_PROFILE = "profile_text"
        private const val KEY_STYLE = "letter_style_default"
        private const val KEY_AVAILABILITY = "profile_availability"
        private const val KEY_SALARY = "profile_salary"
        private const val KEY_LLM_ENABLED = "llm_enabled"
        private const val KEY_LLM_URL = "llm_url"
        private const val KEY_LLM_MODEL = "llm_model"
        private const val KEY_LLM_PROVIDER = "llm_provider"
        private const val KEY_LANGUAGE = "app_language"
        private const val KEY_SOUND = "notification_sound"
        private const val KEY_VIBRATION = "notification_vibration"
        private const val KEY_SMTP_HOST = "smtp_host"
        private const val KEY_SMTP_PORT = "smtp_port"
        private const val KEY_SEND_GAP = "send_gap_seconds"
        private const val KEY_SEND_MAX = "send_max_per_run"
        private const val KEY_SMTP_SEC = "smtp_security"
        private const val KEY_SMTP_USER = "smtp_user"
        private const val KEY_FROM_NAME = "from_name"
        private const val KEY_FROM_EMAIL = "from_email"
        private const val KEY_ATTACHMENTS = "default_attachments"
        private const val KEY_ACTIVE_CV = "active_cv"
        private const val KEY_ATTACH_CV = "attach_cv"
    }
}
