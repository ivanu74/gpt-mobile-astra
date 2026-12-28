# GPT Mobile Astra development roadmap

## Release plan

| Milestone | Scope | Development status |
| --- | --- | --- |
| Astra.1 | Standalone app, signed updates, long Markdown replies | Completed |
| Astra.2 | GPT-6 presets, reasoning controls and Fast Mode | Merged |
| Astra.3 | PDF, Office documents and source files | Merged; device validation pending |
| Astra.4 | Native OpenAI Web Search, citations, usage statistics and agent limits | In progress |
| Astra.5 | Android sharing, voice messages and audio files | Planned |

Merged means the code is in `main`, not that a signed build has passed device testing.

## Completed features

- [PR #2](https://github.com/ivanu74/gpt-mobile-astra/pull/2): Give Astra its own Android application ID so it can coexist with GPT Mobile.
- [PR #3](https://github.com/ivanu74/gpt-mobile-astra/pull/3) and [PR #4](https://github.com/ivanu74/gpt-mobile-astra/pull/4): Build APKs and keep the release signing identity stable across updates.
- [PR #5](https://github.com/ivanu74/gpt-mobile-astra/pull/5): Fix Markdown rendering in long answers.
- [PR #6](https://github.com/ivanu74/gpt-mobile-astra/pull/6): Add GPT-6 presets and context and output limits.
- [PR #7](https://github.com/ivanu74/gpt-mobile-astra/pull/7): Offer five Astra reasoning levels, per-chat overrides and opt-in priority processing.
- [PR #8](https://github.com/ivanu74/gpt-mobile-astra/pull/8): Attach PDF, Word, Excel, PowerPoint, text and source files alongside images using the OpenAI Files and Responses APIs.

## Upcoming features and acceptance criteria

Future PR numbers are tentative.

### Astra.4

- **[PR #9](https://github.com/ivanu74/gpt-mobile-astra/pull/9) — Native OpenAI Web Search (merged; device validation pending).** Let users opt in from chat per eligible profile, explain possible costs and show search activity. Use the Responses API without a separate search key. Make citations clickable in the answer, list sources below it and retain them when reopening a chat. Test streaming, retries, documents, reasoning, Fast Mode and coexistence with external search and MCP tools.
- **[PR #10](https://github.com/ivanu74/gpt-mobile-astra/pull/10) — Usage statistics (merged).** Track time to first answer text, total elapsed time and reasoning tokens per reply revision. Show input and output tokens, estimated cost and generation speed. Distinguish estimates from provider-reported counts and missing data from zero. Price each completed round by returned service tier and context size, deduplicate hosted searches and avoid counting retried events twice. Device validation pending.

- **[PR #11](https://github.com/ivanu74/gpt-mobile-astra/pull/11) — Agent limits (in progress).** Persist six bounded settings, warn about costs, support reset and test runs beyond eight rounds.

### Astra.5

- **#12 — Android Share.** Accept shared text and files in an editable draft. Validate access, format and size before sending. Never send automatically.
- **#13 — Voice and audio.** Record or select audio, allow preview and removal, and explain permission denial and unsupported formats. Only upload after confirmation.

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
