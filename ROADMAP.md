# GPT Mobile Astra development roadmap

## Release plan

| Milestone | Scope | Development status |
| --- | --- | --- |
| Astra.1 | Standalone app, signed updates, long Markdown replies | Completed |
| Astra.2 | GPT-6 presets, reasoning controls and Fast Mode | Merged |
| Astra.3 | PDF, Office documents and source files | Merged; device validation pending |
| Astra.4 | Native OpenAI Web Search, citations, usage statistics and agent limits | Merged; device validation in progress |
| Astra.4.1 | OpenAI function call streaming and MCP reliability | Merged; initial device checks passed, conflict reported |
| Astra.4.2 | Resumable stream recovery and function call validation errors | Merged; device validation pending |
| Astra.5 | Android sharing, About screen, voice messages and audio files | In progress; device validation pending |

Merged means the code is in `main`, not that a signed build has passed device testing.

**Astra.4.3 diagnostics (in review).** Keep only the last 10 OpenAI function validation failures locally, without payloads or credentials. On a device, verify that a synthetic conflict shows the snapshot sizes and U+FFFD counts, that successful calls add nothing, and that copying one entry and clearing the log work in English and Russian. A replacement character does not by itself prove a decoding error.

## Completed features

- [PR #2](https://github.com/ivanu74/gpt-mobile-astra/pull/2): Give Astra its own Android application ID so it can coexist with GPT Mobile.
- [PR #3](https://github.com/ivanu74/gpt-mobile-astra/pull/3) and [PR #4](https://github.com/ivanu74/gpt-mobile-astra/pull/4): Build APKs and keep the release signing identity stable across updates.
- [PR #5](https://github.com/ivanu74/gpt-mobile-astra/pull/5): Fix Markdown rendering in long answers.
- [PR #6](https://github.com/ivanu74/gpt-mobile-astra/pull/6): Add GPT-6 presets and context and output limits.
- [PR #7](https://github.com/ivanu74/gpt-mobile-astra/pull/7): Offer five Astra reasoning levels, per-chat overrides and opt-in priority processing.
- [PR #8](https://github.com/ivanu74/gpt-mobile-astra/pull/8): Attach PDF, Word, Excel, PowerPoint, text and source files alongside images using the OpenAI Files and Responses APIs.
- [PR #9](https://github.com/ivanu74/gpt-mobile-astra/pull/9): Offer opt-in OpenAI Web Search with progress, clickable citations and saved sources alongside external search and MCP tools.
- [PR #10](https://github.com/ivanu74/gpt-mobile-astra/pull/10): Track reply timing, token usage and estimated costs per revision. Price each completed round by returned service tier and context size, deduplicate hosted searches and distinguish unknown costs from zero.
- [PR #11](https://github.com/ivanu74/gpt-mobile-astra/pull/11): Persist six bounded agent settings, warn about costs, support reset and test runs beyond eight rounds.

- [PR #12](https://github.com/ivanu74/gpt-mobile-astra/pull/12): Validate streamed OpenAI function calls before MCP execution and handle repeated or interleaved events within a round.

## Upcoming features and acceptance criteria

### Astra.4.2

- Resume interrupted transport only when safe. Do not reconnect after a collector failure or cancellation.
- Reject the entire round on conflicting arguments, including disagreements with optional final response metadata. Do not substitute the last snapshot. Report the failure in English or Russian without exposing arguments.
- Verify on device with read-only GitHub MCP requests, resumable replies off and on, including cancellation and a network interruption. Synthetic conflicts and large file payloads use local test fixtures, not real writes. The cause of the original snapshot disagreement is not known.

### Astra.4.3 — UTF-8 streaming

- Use Ktor 3.5.2 for [KTOR-9679](https://youtrack.jetbrains.com/issue/KTOR-9679). Preserve UTF-8 across buffer boundaries without relaxing argument validation. The reported size is not a fixed limit.
- Check split code points and large synthetic file calls with resumable replies off and on. Device validation of the reported Cyrillic mismatch is pending.

### Astra.5

- **About.** Show the installed Astra version and build, keep the app description in English, and link to Astra source, installation instructions and licenses. Verify copying the version, opening links and viewing third-party notices on a device.
- **Android Share.** Accept shared text and files in an editable draft. Validate access, format and size before sending. Never send automatically.
- **Voice and audio.** Record or select audio, allow preview and removal, and explain permission denial and unsupported formats. Only upload after confirmation.

## Quality of life improvements

- Adjust model settings directly in chat and choose response verbosity (`verbosity`).
- Show context window usage and warn about expensive requests before sending.
- Save replies and individual code blocks to files.
- Improve tables and long code blocks on small screens.
- Choose a separate model for generating chat titles.
- Request confirmation before write operations.

## Long-term goals

Explore image generation and editing, Code Interpreter, projects and File Search, persistent reasoning and video analysis. These features do not have release dates.

## Development principles

Preserve other providers, local models, Material 3, existing chats and settings. Keep paid tools opt-in. Localize new controls in English and Russian. Keep project documentation in English. Each feature PR must update this roadmap and include tests.

## Release process

1. Branch from `main` for each feature. Review the diff and require successful Kotlin formatting, unit tests, Android lint and debug APK checks before merging.
2. Merge the entire milestone before running [GPT Mobile Astra Release](https://github.com/ivanu74/gpt-mobile-astra/actions/workflows/release-build.yml) manually on `main`. Astra.4 requires search, statistics and agent limits.
3. Verify the package ID, increasing version code, signing certificate and checksums. Install the signed APK over the previous release without uninstalling.
4. Check saved chats and profiles, then exercise new features on a device with the intended provider. Record outstanding limitations separately from CI results.
