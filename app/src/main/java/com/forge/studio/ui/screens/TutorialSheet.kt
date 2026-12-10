package com.forge.studio.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.forge.studio.ui.components.ClayGlassCard
import com.forge.studio.ui.components.ElasticClayChip
import com.forge.studio.ui.theme.ForgeColors

enum class TutorialTopic(val label: String) {
    VAULT("Vault"),
    QUICK_START("Quick Start"),
    DIRECTOR("Director"),
    STUDIO("Studio"),
    PROJECTS("Projects"),
    SETTINGS("Settings")
}

@Composable
fun TutorialDialog(
    initialTopic: TutorialTopic = TutorialTopic.VAULT,
    onDismiss: () -> Unit
) {
    var selectedTopic by remember(initialTopic) { mutableStateOf(initialTopic) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = ForgeColors.ObsidianBg,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, ForgeColors.BorderSubtle),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.88f)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Layers,
                            contentDescription = null,
                            tint = ForgeColors.ElectricCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "How to Use Forge",
                                style = MaterialTheme.typography.titleLarge,
                                color = ForgeColors.TextPrimary
                            )
                            Text(
                                text = "Simple plain-English guide",
                                color = ForgeColors.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = ForgeColors.TextSecondary)
                    }
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TutorialTopic.entries.forEach { topic ->
                        ElasticClayChip(
                            label = topic.label,
                            selected = selectedTopic == topic,
                            accentColor = if (topic == TutorialTopic.VAULT) ForgeColors.ElectricCyan else ForgeColors.MoltenOrange,
                            onClick = { selectedTopic = topic }
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (selectedTopic) {
                        TutorialTopic.VAULT -> {
                            item {
                                GuideBlock(
                                    title = "What is the Vault?",
                                    accent = ForgeColors.ElectricCyan,
                                    paragraphs = listOf(
                                        "Think of Vault as your creative rulebook and brand box. Instead of typing the same instructions about colors, fonts, captions, or video style in every prompt, you set them once in Vault.",
                                        "Every time you make a reel, Forge checks what is turned ON inside Vault and automatically follows those rules."
                                    )
                                )
                            }
                            item {
                                GuideBlock(
                                    title = "1. Skills — Your Editing Rulebooks",
                                    accent = ForgeColors.MoltenOrange,
                                    paragraphs = listOf(
                                        "A Skill is just a small folder of instructions. Inside it is a main note called SKILL.md written in plain words (plus optional helper scripts or templates if you want them).",
                                        "Each Skill card has an ON/OFF switch. Leave a skill ON if you want Forge to follow it on your next reel, or turn it OFF to skip it without deleting it."
                                    )
                                )
                            }
                            item {
                                GuideBlock(
                                    title = "What the 4 Built-in Skills Do",
                                    accent = ForgeColors.EmeraldOk,
                                    bullets = listOf(
                                        "Motion Craft: Makes headlines and cards bounce and slide smoothly instead of popping onto the screen stiffly.",
                                        "Director & Assets: Writes a catchy opening hook, creates a voiceover, picks matching stock clips, and adds sound effects.",
                                        "Audio & Rough-Cut: Cuts out awkward silent pauses, evens out voice volume, and lowers background music whenever someone talks.",
                                        "Visual Check (QA): Takes 3 test snapshots of your rendered video (start, middle, end) and fixes overlapping or cut-off text automatically."
                                    )
                                )
                            }
                            item {
                                GuideBlock(
                                    title = "3 Easy Ways to Add Your Own Skills",
                                    accent = ForgeColors.ElectricCyan,
                                    bullets = listOf(
                                        "Upload from your phone: Tap 'Upload .skill / Files' and pick a .skill or .zip pack, or pick plain .md text files, scripts, fonts, or audio files.",
                                        "Grab from GitHub: Type any public skill repo like remotion-dev/skills (or tap one of the preset chips) and press the download button.",
                                        "Write your own (+ New): Tap 'New', type a simple name like 'My Reel Style', then tap 'Edit' on the card and write simple rules (for example: 'Keep headlines under 5 words' or 'Use energetic pacing'), then tap 'Save'."
                                    )
                                )
                            }
                            item {
                                GuideBlock(
                                    title = "Editing Inside a Skill",
                                    accent = ForgeColors.IndigoAccent,
                                    paragraphs = listOf(
                                        "When you tap 'Edit' on any skill card, you'll see tabs at the top for each file in that skill. SKILL.md is the main rules file. If you ever want to add extra notes, templates, or scripts to that skill, tap '+ Subfile'."
                                    )
                                )
                            }
                            item {
                                GuideBlock(
                                    title = "2. Brand Kits — Colors, Font & Logo",
                                    accent = ForgeColors.MoltenOrange,
                                    bullets = listOf(
                                        "Switch to the 'Brand Kits' tab at the top of Vault to pick a look or make your own.",
                                        "Primary, Accent, and Background Hex: These are color codes (like #FF6B4A). The small colored dot next to each box shows the exact color live.",
                                        "Font & Watermark: Type the font name you want and a short watermark badge text (like your channel name).",
                                        "Attach Logo: Pick a PNG/image logo from your phone so it can appear cleanly on your videos.",
                                        "Safe Zones: Pick Reels / Shorts (9:16), YouTube (16:9), or Square (1:1). Safe zones keep captions and titles away from the screen edges where app buttons sit.",
                                        "Always tap 'Save Brand Kit' when done so your next reel uses your updated colors and logo."
                                    )
                                )
                            }
                        }

                        TutorialTopic.QUICK_START -> {
                            item {
                                GuideBlock(
                                    title = "Make Your First Video in 4 Steps",
                                    accent = ForgeColors.MoltenOrange,
                                    bullets = listOf(
                                        "Step 1 — Settings: Add your GitHub Token, GitHub Username, and Gemini API key. Tap 'Verify' and then 'Sync Engine' once to set up your cloud renderer.",
                                        "Step 2 — Vault: Make sure the Skills you want are switched ON and choose your Brand Kit colors.",
                                        "Step 3 — Director: Pick video shape (9:16 for Reels/Shorts, 16:9 for YouTube), length, and voice. Type your idea and tap 'Create Reel'.",
                                        "Step 4 — Studio: Watch the live progress steps, preview the finished video, and tap 'Save MP4' to save it to your phone's Movies/Forge folder."
                                    )
                                )
                            }
                        }

                        TutorialTopic.DIRECTOR -> {
                            item {
                                GuideBlock(
                                    title = "Creating Reels on the Director Screen",
                                    accent = ForgeColors.MoltenOrange,
                                    bullets = listOf(
                                        "Autonomous Mode: Just describe your idea or topic. Forge writes the script, creates the voiceover, finds visuals, and puts the video together.",
                                        "From Footage Mode: Tap 'Stage Clips/Audio' to pick your own video clips or recordings. Forge trims silences, adds punch-in zooms, and adds captions.",
                                        "Format & Voice: Pick 9:16, 16:9, or 1:1, choose 30 or 60 FPS, pick a narrator voice, and drag the Duration slider (15s to 90s).",
                                        "Send vs Create Reel: Tap the Send arrow button to chat and plan steps with the AI first. Tap 'Create Reel' to build and render the video in the cloud right away.",
                                        "Starting another video: After a reel finishes or fails, typing a new prompt automatically creates a fresh project so your previous reel stays safe."
                                    )
                                )
                            }
                        }

                        TutorialTopic.STUDIO -> {
                            item {
                                GuideBlock(
                                    title = "Previewing, Exporting & Deleting in Studio",
                                    accent = ForgeColors.EmeraldOk,
                                    bullets = listOf(
                                        "Live Progress: Watch each stage turn green from Planning through Visual QA until Done.",
                                        "Storyboard vs Cloud Video: Scrub through the animated storyboard preview anytime, or switch to 'Cloud Video' once rendering finishes to play the final MP4.",
                                        "QA Snapshots: Check the 3 preview images (10%, 50%, 90%) to inspect how your reel looks.",
                                        "Save, Share, Re-Render, or Delete: Save the MP4 to Movies/Forge, share it to another app, re-render the project, or delete a finished/failed project cleanly.",
                                        "Code & FX Tab: Switch to 'Code & FX' at the top of Studio to adjust video speed, brightness/contrast, captions, or edit the video code directly."
                                    )
                                )
                            }
                        }

                        TutorialTopic.PROJECTS -> {
                            item {
                                GuideBlock(
                                    title = "Managing Projects & Folders",
                                    accent = ForgeColors.ElectricCyan,
                                    bullets = listOf(
                                        "All Projects in One Place: See every reel you started, completed, or had fail.",
                                        "Folders & Files: Tap 'Folders' on any project card to expand separate folders (src/, public/, ffmpeg/, renders/, config/) and see exact file names inside.",
                                        "Jump Straight to Files: Tap any editable file name inside a folder to open it directly in the Code editor.",
                                        "Switch, Create, or Delete: Open any project in Director or Studio, tap '+ New' to create an empty project, or tap the trash icon to delete projects you no longer need."
                                    )
                                )
                            }
                        }

                        TutorialTopic.SETTINGS -> {
                            item {
                                GuideBlock(
                                    title = "Setting Up Your Cloud Keys",
                                    accent = ForgeColors.IndigoAccent,
                                    bullets = listOf(
                                        "GitHub Token & Username: Create a GitHub Personal Access Token with 'repo' and 'workflow' permissions enabled. Forge uses your GitHub repository to run the heavy video rendering in the cloud so your phone stays fast.",
                                        "Verify vs Sync Engine: Tap 'Verify' to check your login and repo. Tap 'Sync Engine' to create or update the repo with your latest Vault skills and Brand Kit.",
                                        "Gemini API Key: Required for writing video scripts, generating animations, and checking the final frames.",
                                        "Optional Keys: Add a Pexels key for real stock videos, ElevenLabs for premium voices, or fal.ai for AI-generated video clips.",
                                        "Director AI: Pick which AI model helps you chat and plan in the Director tab (Demo works offline with templates without any key)."
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideBlock(
    title: String,
    accent: Color,
    paragraphs: List<String> = emptyList(),
    bullets: List<String> = emptyList()
) {
    ClayGlassCard(
        cornerRadius = 16.dp,
        highlightColor = accent,
        contentPadding = PaddingValues(14.dp)
    ) {
        Text(
            text = title,
            color = accent,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
        paragraphs.forEach { text ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = text,
                color = ForgeColors.TextPrimary,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }
        bullets.forEach { itemText ->
            Spacer(Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = "•",
                    color = accent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Text(
                    text = itemText,
                    color = ForgeColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }
        }
    }
}
