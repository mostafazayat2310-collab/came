package com.studiocam.pro.model

enum class CameraMode(val labelAr: String, val badgeAr: String, val recommendedMic: MicMode? = null, val recommendedFilter: CinemaFilter? = null) {
    STUDIO("استوديو", "استوديو برو", MicMode.PODCAST_ISOLATION, CinemaFilter.PURE_STUDIO),
    CINEMA("سينمائي", "سينما 2.39:1", MicMode.AUPHONIC_PRO, CinemaFilter.HOLLYWOOD_TEAL_ORANGE),
    PORTRAIT("بورتريه", "عزل خلفية AI", MicMode.PODCAST_ISOLATION, CinemaFilter.WARM_NATURAL),
    QURAN_STUDIO("قرآن وإنشاد", "استوديو التلاوة", MicMode.QURAN_REVERB, CinemaFilter.WARM_NATURAL)
}

enum class MicMode(val labelAr: String, val shortAr: String, val descriptionAr: String) {
    PODCAST_ISOLATION(
        labelAr = "شرح / عزل قوي",
        shortAr = "عزل ضوضاء",
        descriptionAr = "يعزل الشارع، العربيات، المروحة، وأصوات البيت تمامًا مع تنقية صوتك"
    ),
    AUPHONIC_PRO(
        labelAr = "أوفونيك برو",
        shortAr = "Auphonic -16",
        descriptionAr = "معايرة تلقائية لمستوى الصوت (LUFS) + إلغاء زنة الكهرباء 50/60Hz + دفء إذاعي"
    ),
    QURAN_REVERB(
        labelAr = "قرآن / إنشاد",
        shortAr = "ريفرب داتورو",
        descriptionAr = "مكتبة Dattorro Plate Reverb الاحترافية + De-Esser قبل الريفرب لصوت صافي وفخم"
    )
}

enum class CinemaFilter(val id: Int, val labelAr: String) {
    ORIGINAL(0, "أصلي"),
    PURE_STUDIO(1, "استوديو نقي"),
    HOLLYWOOD_TEAL_ORANGE(2, "هوليوود T&O"),
    KODAK_GOLD(3, "كوداك جولد"),
    FUJI_CLASSIC(4, "فوجي كلاسيك"),
    MOODY_CINEMA(5, "سينما هادئ"),
    NOIR_BW(6, "نوار أبيض وأسود"),
    WARM_NATURAL(7, "دافئ طبيعي")
}

enum class VideoResolution(val label: String, val width: Int, val height: Int, val bitrate: Int) {
    FHD_1080P("1080p", 1080, 1920, 14_000_000),
    HD_720P("720p", 720, 1280, 8_000_000)
}

data class BeautySettings(
    val smoothing: Float = 0.35f,   // 0..1 skin bilateral smooth
    val brighten: Float = 0.12f,    // 0..1 subtle face lift
    val warmth: Float = 0.08f       // 0..1 natural rosy glow
)

data class StudioUiState(
    val cameraMode: CameraMode = CameraMode.STUDIO,
    val micMode: MicMode = MicMode.PODCAST_ISOLATION,
    val filter: CinemaFilter = CinemaFilter.PURE_STUDIO,
    val resolution: VideoResolution = VideoResolution.FHD_1080P,
    val fps: Int = 30,
    val isFrontCamera: Boolean = true,
    val torchEnabled: Boolean = false,
    val gridEnabled: Boolean = true,
    val letterboxEnabled: Boolean = false,
    val captionsEnabled: Boolean = false,
    val burnCaptionsInVideo: Boolean = true,
    val micGainDb: Int = 0, // 0, +3, +6
    val beauty: BeautySettings = BeautySettings(),
    val bokehStrength: Float = 0.72f,
    val zoomRatio: Float = 1.0f,
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val recordingSeconds: Long = 0L,
    val audioLevel: Float = 0f,     // 0..1 normalized VU meter
    val liveCaptionText: String = "",
    val statusBanner: String? = null
)
