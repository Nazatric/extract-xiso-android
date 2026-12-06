package com.nazatric.extractxiso.core

/**
 * Source formats the engine can read.  The numeric values match the native
 * constants in `api/xiso_api.h` and `core/image_source.h`; changing them here
 * without changing the C++ side breaks probing.
 */
enum class SourceKind(val code: Int, val label: String) {
    Unknown(0, "Unrecognised"),
    Iso(1, "ISO / XISO"),
    God(2, "GOD"),
    Cci(3, "CCI"),
    Cso(4, "CSO"),
    Zar(5, "ZAR"),
    Folder(6, "XEX folder"),
    ;

    val isImage: Boolean get() = this != Folder && this != Unknown

    companion object {
        fun fromCode(code: Int): SourceKind = entries.firstOrNull { it.code == code } ?: Unknown
    }
}

/** Output targets.  Values match `OutputKind` in `core/job.h`. */
enum class OutputKind(val code: Int, val label: String, val extension: String, val summary: String) {
    Extract(
        code = 0,
        label = "Extract",
        extension = "",
        summary = "Full file tree with executables",
    ),
    Iso(
        code = 1,
        label = "ISO / XISO",
        extension = "iso",
        summary = "Standard XDVDFS image",
    ),
    God(
        code = 2,
        label = "GOD",
        extension = "",
        summary = "Xbox 360 content package",
    ),
    Cci(
        code = 3,
        label = "CCI",
        extension = "cci",
        summary = "LZ4 block image, fast",
    ),
    Cso(
        code = 4,
        label = "CSO",
        extension = "cso",
        summary = "LZ4 compressed image",
    ),
    Zar(
        code = 5,
        label = "ZAR",
        extension = "zar",
        summary = "Zstandard archive",
    ),
    ;

    /**
     * Only the single-container image targets are cut into numbered parts; a
     * GOD package is a folder of blocks and a ZAR stays one file.
     */
    val isSplittable: Boolean
        get() = this == Iso || this == Cci || this == Cso

    companion object {
        fun fromCode(code: Int): OutputKind = entries.firstOrNull { it.code == code } ?: Iso
    }
}

/** Compression effort shared by CCI, CSO and ZAR. */
enum class CompressionLevel(val code: Int, val label: String, val detail: String) {
    Fast(1, "Fast", "LZ4 level 3 / Zstd level 3"),
    Balanced(2, "Balanced", "LZ4 level 9 / Zstd level 12"),
    Maximum(3, "Maximum", "LZ4 level 12 / Zstd level 19"),
    ;

    companion object {
        fun fromCode(code: Int): CompressionLevel = entries.firstOrNull { it.code == code } ?: Balanced
    }
}

/** What to do when the destination already contains the target name. */
enum class OverwritePolicy(val label: String) {
    Ask("Ask every time"),
    Skip("Skip the job"),
    Overwrite("Overwrite"),
    Rename("Keep both (rename)"),
    ;

    companion object {
        fun fromName(name: String?): OverwritePolicy =
            entries.firstOrNull { it.name == name } ?: Ask
    }
}

/**
 * Mirror of the native compatibility matrix.  The engine is the source of
 * truth (`xiso_is_conversion_supported`); this table lets Compose filter the
 * selector without a JNI call per recomposition, and unit tests assert that the
 * two agree.
 */
object Compatibility {
    private val folderTargets = setOf(OutputKind.Iso, OutputKind.God, OutputKind.Cci, OutputKind.Cso, OutputKind.Zar)
    private val imageTargets = setOf(
        OutputKind.Extract,
        OutputKind.Iso,
        OutputKind.God,
        OutputKind.Cci,
        OutputKind.Cso,
        OutputKind.Zar,
    )

    fun supports(source: SourceKind, target: OutputKind): Boolean = when (source) {
        SourceKind.Unknown -> false
        SourceKind.Folder -> target in folderTargets
        else -> target in imageTargets
    }

    /** Ordered list used by the format selector. */
    fun targetsFor(source: SourceKind): List<OutputKind> {
        if (source == SourceKind.Unknown) return emptyList()
        return OutputKind.entries.filter { supports(source, it) }
    }

    /**
     * The engine refuses to build a GOD package from a folder that has no Xbox
     * 360 launcher, and it cannot extract a folder.  These are the extra
     * per-source hints shown under the selector.
     */
    fun helperText(source: SourceKind, target: OutputKind): String = when {
        source == SourceKind.Unknown -> "Choose a source first"
        !supports(source, target) -> "Not available for ${source.label}"
        target == OutputKind.God -> "Xbox 360 only; Xbox games stay playable in Xemu from ISO"
        target == OutputKind.Extract -> "Writes the complete game folder"
        target == OutputKind.Iso -> "Uncompressed; widest emulator support"
        target == OutputKind.Cci || target == OutputKind.Cso -> "Smaller than ISO, random access kept"
        target == OutputKind.Zar -> "Smallest file, verified with Zstandard"
        else -> target.summary
    }
}
