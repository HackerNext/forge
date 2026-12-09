package com.forge.studio.data.remote.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class AgentToolSpec(
    val name: String,
    val description: String,
    val parametersSchema: JsonObject
)

object AgentToolDefinitions {

    val allTools: List<AgentToolSpec> = listOf(
        AgentToolSpec(
            name = "inspect_workspace",
            description = "List all files, attached media assets, and project video configuration (width, height, fps, duration, renderMode).",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
            }
        ),
        AgentToolSpec(
            name = "read_file",
            description = "Read the full contents of a file in the Remotion/FFmpeg workspace with line numbers.",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("path") {
                        put("type", "string")
                        put("description", "Workspace-relative file path, e.g. src/Root.tsx or ffmpeg/pipeline.json")
                    }
                }
                putJsonArray("required") { add("path") }
            }
        ),
        AgentToolSpec(
            name = "write_file",
            description = "Create or overwrite a workspace file (such as src/Root.tsx, src/MainVideo.tsx, src/scenes/Hero.tsx, or ffmpeg/pipeline.json).",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("path") {
                        put("type", "string")
                        put("description", "Workspace-relative file path")
                    }
                    putJsonObject("content") {
                        put("type", "string")
                        put("description", "Complete valid file contents")
                    }
                }
                putJsonArray("required") {
                    add("path")
                    add("content")
                }
            }
        ),
        AgentToolSpec(
            name = "edit_file",
            description = "Perform an exact search-and-replace diff on an existing workspace file.",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("path") {
                        put("type", "string")
                        put("description", "Workspace-relative file path")
                    }
                    putJsonObject("target") {
                        put("type", "string")
                        put("description", "Exact existing text substring to replace")
                    }
                    putJsonObject("replacement") {
                        put("type", "string")
                        put("description", "Replacement text")
                    }
                }
                putJsonArray("required") {
                    add("path")
                    add("target")
                    add("replacement")
                }
            }
        ),
        AgentToolSpec(
            name = "plan_storyboard",
            description = "Publish a structured multi-scene storyboard plan so the user can preview scenes and timeline tracks immediately.",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("title") { put("type", "string") }
                    putJsonObject("compositionId") { put("type", "string") }
                    putJsonObject("audioMood") { put("type", "string") }
                    putJsonObject("scenes") {
                        put("type", "array")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("title") { put("type", "string") }
                                putJsonObject("headline") { put("type", "string") }
                                putJsonObject("subheadline") { put("type", "string") }
                                putJsonObject("startFrame") { put("type", "integer") }
                                putJsonObject("endFrame") { put("type", "integer") }
                                putJsonObject("transition") { put("type", "string") }
                                putJsonObject("accentHex") { put("type", "string") }
                                putJsonObject("backgroundHex") { put("type", "string") }
                            }
                            putJsonArray("required") {
                                add("title")
                                add("headline")
                                add("startFrame")
                                add("endFrame")
                            }
                        }
                    }
                }
                putJsonArray("required") {
                    add("title")
                    add("scenes")
                }
            }
        ),
        AgentToolSpec(
            name = "update_ffmpeg_pipeline",
            description = "Update ffmpeg/pipeline.json using structured parameters for trimming, speed, color grading, fade in/out, audio normalization, and burned-in captions.",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("inputAssetPath") { put("type", "string") }
                    putJsonObject("trimStartSec") { put("type", "number") }
                    putJsonObject("trimEndSec") { put("type", "number") }
                    putJsonObject("speedFactor") { put("type", "number") }
                    putJsonObject("normalizeAudio") { put("type", "boolean") }
                    putJsonObject("fadeInSec") { put("type", "number") }
                    putJsonObject("fadeOutSec") { put("type", "number") }
                    putJsonObject("brightness") { put("type", "number") }
                    putJsonObject("contrast") { put("type", "number") }
                    putJsonObject("saturation") { put("type", "number") }
                    putJsonObject("vignette") { put("type", "boolean") }
                    putJsonObject("subtitles") {
                        put("type", "array")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("startSec") { put("type", "number") }
                                putJsonObject("endSec") { put("type", "number") }
                                putJsonObject("text") { put("type", "string") }
                            }
                            putJsonArray("required") {
                                add("startSec")
                                add("endSec")
                                add("text")
                            }
                        }
                    }
                }
            }
        ),
        AgentToolSpec(
            name = "run_static_check",
            description = "Validate TSX syntax, balanced JSX/braces, Remotion <Composition> registration, and FFmpeg pipeline constraints before pushing to GitHub.",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
            }
        ),
        AgentToolSpec(
            name = "commit_workspace_to_github",
            description = "Commit all Remotion TSX files, ffmpeg/pipeline.json, and attached media assets atomically to the connected GitHub repository.",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("commitMessage") {
                        put("type", "string")
                        put("description", "Descriptive git commit message")
                    }
                }
                putJsonArray("required") { add("commitMessage") }
            }
        ),
        AgentToolSpec(
            name = "trigger_cloud_render",
            description = "Trigger GitHub Actions workflow_dispatch (forge-render.yml) to run Remotion + FFmpeg in the cloud and wait for completion + artifact download.",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("compositionId") {
                        put("type", "string")
                        put("description", "Remotion composition ID registered in Root.tsx")
                    }
                }
            }
        ),
        AgentToolSpec(
            name = "inspect_render_result",
            description = "Read the downloaded render report, FFprobe video/audio stream metadata, extracted frame count, or failure diagnostics from the latest cloud render.",
            parametersSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
            }
        )
    )

    fun toAnthropicTools(): JsonArray = buildJsonArray {
        allTools.forEach { spec ->
            add(
                buildJsonObject {
                    put("name", spec.name)
                    put("description", spec.description)
                    put("input_schema", spec.parametersSchema)
                }
            )
        }
    }

    fun toOpenAiTools(): JsonArray = buildJsonArray {
        allTools.forEach { spec ->
            add(
                buildJsonObject {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", spec.name)
                        put("description", spec.description)
                        put("parameters", spec.parametersSchema)
                    }
                }
            )
        }
    }

    fun toGeminiTools(): JsonArray = buildJsonArray {
        add(
            buildJsonObject {
                putJsonArray("functionDeclarations") {
                    allTools.forEach { spec ->
                        val props = spec.parametersSchema["properties"] as? JsonObject
                        add(
                            buildJsonObject {
                                put("name", spec.name)
                                put("description", spec.description)
                                if (props != null && props.isNotEmpty()) {
                                    put("parameters", spec.parametersSchema)
                                }
                            }
                        )
                    }
                }
            }
        )
    }
}
