package com.skygrade.app.grade

/**
 * What a clip was filmed with, which the user says after picking it. It decides which tools there are and how the sliders
 * work. The shader in [GradeEffect] knows each one by its place in this list.
 */
enum class Film(
    val label: String, val detail: String, val tools: List<Tool>,
    /** Whether to look for gyro data and offer to stabilise. */
    val gyro: Boolean = false,
    /** Where imported LUTs are saved, or null if this kind of clip doesn't need any. Each kind of log has its own. */
    val luts: String? = null,
    /** LUTs that come with the app, as a folder in the assets. */
    val builtIn: String? = null,
    /** What to say about those. */
    val madeFor: String = "",
) {
    DLog("D-Log drone footage", "DJI drones like the Avata 2. LUTs, sliders and stabilising.", Tool.entries, gyro = true,
        luts = "luts", builtIn = "luts-dlog", madeFor = "Made for the DJI Avata 2"),

    /** The Log switch in Samsung's camera app. The curve is the same on every Galaxy phone that has it. */
    SamsungLog("S24 Ultra Log", "Filmed with Log switched on. LUTs and sliders made for it.", Tool.entries,
        luts = "luts-s24-own", builtIn = "luts-s24", madeFor = "Made for S24 Ultra Log"),

    Normal("Normal video", "Any camera, no log. Just the sliders.", Tool.entries - Tool.Strength),
}
