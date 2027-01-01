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
| Astra.4.3 | Ktor UTF-8 streaming fix and local validation diagnostics | Merged; device validation pending |
| Astra.4.4 | Compaction reliability and bounded historical MCP evidence | Merged; manual compaction checked on device, automatic and repeated compaction pending |
| Astra.5 | Android sharing, About screen, voice messages and audio files | About and single-file sharing merged; sharing a link to a new chat checked on device |
| Astra.5.1 | Readable Markdown tables in chat | Merged; device validation pending |
| Astra.5.2 | Minimal diagnostics for stopped replies | Merged; HTTP and resume entries observed on device |
| Astra.5.3 | Manual compaction progress and duplicate request prevention | Merged; device validation pending |
| Astra.5.4 | OpenAI stream recovery across keepalives | Merged; device validation pending |
| Astra.5.5 | Local next-request context usage in the composer | Merged; device validation pending |
| Astra.5.5.1 | Tool queue and per-call result persistence | Merged; device validation pending |
| Astra.5.6 | Native MP3 attachments for the current GPT-6.3 Astra reply | Merged; initial device check passed |
| Astra.5.7 | Response verbosity in the profile and chat | In review; device validation pending |

Merged means the code is in `main`, not that a signed build has passed device testing.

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
- [PR #14](https://github.com/ivanu74/gpt-mobile-astra/pull/14): Separate stream recovery from collector failures and reject conflicting arguments before executing any calls in the round.
- [PR #15](https://github.com/ivanu74/gpt-mobile-astra/pull/15): Show the installed Astra version and build, app description, project links and licenses.
- [PR #16](https://github.com/ivanu74/gpt-mobile-astra/pull/16): Use Ktor 3.5.2 for [KTOR-9679](https://youtrack.jetbrains.com/issue/KTOR-9679) without relaxing argument validation.
- [PR #17](https://github.com/ivanu74/gpt-mobile-astra/pull/17): Keep up to ten recent OpenAI function validation errors in a private on-device log.
- [PR #18](https://github.com/ivanu74/gpt-mobile-astra/pull/18): Budget retained outcomes, adapt summary retries, preserve the full OpenAI compact window and avoid replaying covered exchanges. Share the private diagnostic log.
- [PR #19](https://github.com/ivanu74/gpt-mobile-astra/pull/19): Bound historical MCP evidence and guard against duplicate writes within a reply, including across compaction.
- [PR #20](https://github.com/ivanu74/gpt-mobile-astra/pull/20): Receive text, links and one shared file at a time in editable drafts.
- [PR #21](https://github.com/ivanu74/gpt-mobile-astra/pull/21): Wrap Markdown table headers and cells and scroll wide tables horizontally.
- [PR #22](https://github.com/ivanu74/gpt-mobile-astra/pull/22): Record minimal local diagnostics for stopped replies.
- [PR #23](https://github.com/ivanu74/gpt-mobile-astra/pull/23): Show manual compaction progress and prevent duplicate requests per chat.
- [PR #24](https://github.com/ivanu74/gpt-mobile-astra/pull/24): Ignore transport keepalives when tracking OpenAI stream output and resume positions.
- [PR #25](https://github.com/ivanu74/gpt-mobile-astra/pull/25): Show estimated next-request context usage beside Thinking.
- [PR #26](https://github.com/ivanu74/gpt-mobile-astra/pull/26): Show queued and active tools separately and persist each result as it arrives.
- [PR #27](https://github.com/ivanu74/gpt-mobile-astra/pull/27): Attach one MP3 for the current reply without replaying it in later messages.

## Upcoming features and acceptance criteria

### Pending device checks for Astra.4.2 and Astra.4.3

- Verify read-only GitHub MCP requests with resumable replies off and on, including cancellation and a network interruption. Use local fixtures for conflicts, split code points and large file calls. The cause of the original Cyrillic snapshot mismatch is not confirmed.
- Verify that a synthetic conflict shows snapshot sizes and U+FFFD counts, that successful calls add nothing, and that copying one entry and clearing the log work in English and Russian. A replacement character does not by itself prove a decoding error.

### Astra.4.4

- **Initial device check.** Manual compaction of the previously failing long chat succeeded. Follow-up GitHub reads and context recall worked without reported agent errors. There was no pre-compaction token baseline.
- **Remaining checks.** Try automatic and repeated compaction, reopen the chat and check the original messages, selected revisions and attachments. Test cancellation, failures, fallback diagnostics and both locales. Verify an additional provider and a local model if available. Use synthetic tools for duplicate-write checks.

### Astra.5

- **About (merged).** Verify copying the version, opening links and viewing third-party notices on a device.
- **Android Share (merged).** Sharing a link to a new chat worked on device. Verify images, documents, captions, current and recent chats, draft confirmation and manual sending. Test cold and warm launches, rotation, cancellation, multiple-file rejection, repeated shares, invalid grants, mixed profiles and OAuth on a device. Check saved and duplicated attachments after restart.
- **Voice and audio.** MP3 selection is tracked in Astra.5.6. Recording and playback are out of scope for that milestone.

### Astra.5.1

- **Markdown tables.** Check wrapping in headers and data cells, row dividers, top alignment and horizontal scrolling. Reopen a saved two-column reply and try a wide table, large fonts, inline formatting and streaming. Keep the existing long-message limits. Preserving table structure across separate Markdown slices is a follow-up.

### Astra.5.2

- **Agent errors.** Verify one short local entry for an unrecoverable OpenAI stream, a final generation HTTP error or timeout, and a run, round or tool count limit. Check that partial text is retained and successful recovery and manual cancellation do not add generation errors. Check both locales and the shared ten-entry limit. Do not trace requests or change recovery behavior.

### Astra.5.3

- **Manual compaction.** Verify immediate feedback and a single operation per chat across rapid taps, multiple profiles, rotation, backgrounding and reopening the chat. Check that other chats remain usable and that stopping, failure and completion clear the indicator. Verify saved history, existing checkpoints, automatic compaction and follow-up replies. Test English and Russian on device.

### Astra.5.4

- **Streaming recovery.** Ignore [OpenAI background stream keepalives](https://developers.openai.com/api/docs/guides/background/#streaming-a-background-response) with or without a sequence number. Use loopback HTTP tests to verify the resume cursor, partial output flag, completion, replay protection and strict tool argument validation without live API calls.
- **Device checks.** Try a long resumable reply and a read-only MCP task, including a brief network interruption. Check for missing or repeated output and unexpected resume errors. The cause of previous EOF and network errors on device is unconfirmed.

### Astra.5.5

- **Context usage.** Show estimated input and the model window next to Thinking. Keep output reserve separate, show remaining space and warn before likely compaction. Use local data only and reuse historical estimates during typing. Keep send validation and compaction policy unchanged.
- **Device checks.** Try short and long drafts, different revisions, MCP history, attached files and a saved checkpoint. Check the meter after manual compaction, changing the window, reopening a chat and switching models. Try multiple profiles, an unknown window, large fonts and both locales. Verify that editing a draft does not contact providers or MCP servers.

### Astra.5.5.1

- **Tool execution.** Distinguish queued calls from running calls. Record each returned result before reusing its slot. Keep results in request order for the provider and compaction, even when calls finish out of order. Do not change provider request parameters.
- **Device checks.** With concurrency set to one, try a batch of four read-only MCP calls. Check the counts in English and Russian. Stop during the second call and reopen the chat: the first result should remain available, with no stale active calls. Repeat with a higher limit and verify that faster results appear without waiting for slower ones.

### Astra.5.6

- **Audio attachments.** Accept one MP3 up to five minutes and 15 MiB via the document picker for official OpenAI `gpt-6.3-astra` profiles. Validate the file and selected profiles before upload. Request 24-hour file expiry. Count audio by duration for the current reply only. Preserve it locally and on live continuation, not in later requests or manual compaction. Do not change models or add transcription, playback, microphone access or audio sharing.
- **Initial device check.** A three-minute, 5 MB dialogue uploaded successfully and produced a usable transcript with explanations on a Redmi 12.
- **Remaining checks.** Try VBR and tagged MP3s, invalid files, mixed profiles and a draft with a document. Check removal, context changes, both locales, usage, streaming recovery, follow-up questions, manual compaction and the saved card after reopening. Verify old documents and images still work.

### Astra.5.7

- **Response verbosity.** Offer Brief, Balanced and Detailed for official OpenAI `gpt-6.3-astra` profiles. Inherit each profile's setting unless overridden in chat. Omit the parameter by default and on auxiliary summaries. Keep the selection stable through tool rounds without changing reasoning or Fast Mode.
- **Device checks.** Test a new draft, a saved chat, reopening, duplication, mixed profiles and reset in both locales. Check access with extended thinking on and off and verify the context meter remains usable.

## Quality of life improvements

- Adjust other model settings directly in chat.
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
