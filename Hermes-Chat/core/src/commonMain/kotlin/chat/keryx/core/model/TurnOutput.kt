package chat.keryx.core.model

/** What a file a turn wrote is, as far as showing it goes. */
enum class OutputKind {
    /** A picture the chat draws: png, jpg, webp, gif. */
    IMAGE,
    /** A drawing as text (svg): shown by the page viewer, which renders it sharp. */
    VECTOR,
    VIDEO,
    AUDIO,
    /** A mesh for a printer or a scene: stl, obj, 3mf. Previewed in 3D. */
    MODEL,
    PDF,
    /** A web page the agent wrote: html. */
    PAGE,
}

/**
 * One file a turn's tools wrote (3.2). [path] is where it is on the gateway host; [toolId]
 * names the call that wrote it last, which is what the phone keeps its copy under, so a
 * reopened chat shows the file as the turn left it without fetching it again.
 */
data class TurnOutput(
    val path: String,
    val name: String,
    val kind: OutputKind,
    val toolId: String,
)
