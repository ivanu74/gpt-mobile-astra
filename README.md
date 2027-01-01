<div align="center">

<img width="200" height="200" src="./images/logo.png" alt="GPT Mobile logo">

# GPT Mobile Astra

An Android chat app for using your own API keys, comparing models, and asking questions about documents.

[![Android 12+](https://img.shields.io/badge/Android-12%2B-green)](https://github.com/ivanu74/gpt-mobile-astra/actions/workflows/release-build.yml)

</div>

Astra is an independent fork of [GPT Mobile](https://github.com/Taewan-P/gpt_mobile). It adds controls for OpenAI reasoning and priority processing while retaining support for other providers and optional on-device models. The app uses Kotlin, Jetpack Compose, and Material 3.

See the [development roadmap](ROADMAP.md) for milestones and upcoming features.

## Install and update

1. Open [GPT Mobile Astra Release](https://github.com/ivanu74/gpt-mobile-astra/actions/workflows/release-build.yml) while signed in to GitHub.
2. Choose a successful run on `main` and download the `GPT-Mobile-Astra-release-<number>` artifact, if available. Do not use `unsigned-release`.
3. Extract the archive and install the `.apk` file on an Android 12 or newer device.

Astra uses the package ID `dev.chungjungsoo.gptmobile.astra`, so it can run alongside the original GPT Mobile app. To update Astra without uninstalling it, install a newer APK signed with the same release key. The original app's store listings do not distribute Astra updates.

Open **Settings → About** and tap **GPT Mobile Astra** to copy the installed version and build number. The same screen links to the source code, these installation instructions and the project license. Third-party licenses are available in the app.

## Start a chat

Open **Settings**, add a provider profile, enter your API key for hosted models, and choose a model. Enable the profile and select it when starting a chat. Select multiple profiles to compare their replies to the same message. Each hosted provider may bill you separately.

Supported providers include OpenAI, Anthropic, Google Gemini, Groq, Mistral, Ollama, and OpenRouter. You can also configure custom API endpoints and model IDs. Model availability and supported features depend on the provider and your account.

Markdown table headings and cells wrap onto multiple lines. Swipe horizontally on a wide table to see the other columns. This also works in saved replies without regenerating them.

## OpenAI controls

- **Model presets:** The catalog includes GPT-6 Astra, Sol, Terra, and Luna alongside GPT-5 presets.
- **Reasoning:** Enable extended thinking for `gpt-6.3-astra` and choose `low`, `medium`, `high`, `xhigh`, or `max`. Set a default in the profile or override it for a single chat.
- **Response verbosity:** For `gpt-6.3-astra` on the official OpenAI API, choose **Brief**, **Balanced** or **Detailed** in the profile. **Model default** leaves `text.verbosity` unset. In chat, open **Thinking → Response verbosity** (or **Response verbosity** directly if thinking is unavailable). The override applies to eligible profiles in this chat until you choose **Use profile settings**. It affects new replies, not thinking effort, the token limit or a reply already in progress.
- **Fast Mode:** Turn this on for an eligible Astra profile to request priority processing (`service_tier: priority`) from the official OpenAI API. It is off by default and may cost more. The setting applies only to that profile.
- **Resumable replies:** If a stream is interrupted, Astra can reconnect to the same background response. Connection keepalives do not count as reply output or change where the stream resumes.

## OpenAI Web Search

In chat, select **Web search** for an eligible OpenAI profile and confirm the cost notice. This setting is off by default and applies across chats using that profile. Tap again to disable it. OpenAI decides when to search and may bill separately. Search queries can reflect your messages and attachments. No separate search API key is required. External search tools and MCP assignments are independent.

## Context usage

While composing, `~48K / 256K` next to **Thinking** means roughly 48,000 input tokens before any new compaction, out of a 256,000-token window. `?` means the window is not known locally. Tap the meter to see the reply reserve and remaining space in context settings. With several profiles, the meter prioritizes a draft that may not fit, then the fullest known budget. Use the chat menu to inspect another profile.

The estimate includes the draft, ready attachments, selected replies, valid checkpoints, instructions, assigned tools and bounded tool history. It uses local data without requesting model metadata or discovering MCP tools while you type. Document sizes and previously unseen tool schemas are rough approximations. A warning does not block sending or start compaction. Actual provider usage and the decision to compact can differ from the preview.

## Reply statistics

Tap the token counts under a completed Responses reply to see cached input, reasoning output, time to first text and average output tokens per second over the entire run, including tool waits. Cached and reasoning tokens are subsets, not extra tokens.

For the official OpenAI API, Astra estimates USD charges per completed round using the returned model and service tier, reported usage and unique completed web search calls. The [public rates](https://developers.openai.com/api/docs/pricing/) are bundled, not live. Estimates exclude auxiliary requests, external tools and account-specific adjustments. Missing billing details or unsupported rates mean unknown, not free. Use your provider invoice for actual charges.

## Share from another Android app

Choose **Share → GPT Mobile Astra** for text, a link, or **one file at a time** with an optional caption. Choose a new chat, the open chat or one of up to ten recent chats. If the composer already has a draft, confirm before appending. Review the message and attachments, then tap **Send** yourself. Sharing does not open links, run tools or send a message.

- Share JPEG, PNG, GIF, WebP, BMP or a document listed below. Documents require enabled official OpenAI profiles. Image support depends on the model.
- The sending app must grant read access. Astra checks the format and copies the file privately without requesting general storage access. Shared text is limited to 200,000 UTF-16 units and the combined attachment size at import must be less than 50 MB.
- Multiple distinct files in one share are rejected together. Share again into the same open draft or add more files in the editor. Normal provider and request limits still apply.
- Cancel before choosing a destination to discard the private import. Once added, remove attachments in the editor. Unsent drafts are not guaranteed to survive process death.

## Attach documents

In a chat where every selected profile uses the official OpenAI API, tap the document icon next to the image attachment button. Choose a file, check its name and size, then send it with or without a question. You can include images in the same message.

- **Documents:** PDF, Word (`.doc`, `.docx`), Excel (`.xls`, `.xlsx`), and PowerPoint (`.ppt`, `.pptx`).
- **Data and text:** CSV, TSV, Markdown, plain text, JSON, XML, YAML, and TOML.
- **Source files:** Kotlin, Java, Python, JavaScript, TypeScript, C, C++, and other supported extensions.

Files must be nonempty. For requests containing documents, attachments must total **less than 50 MB**, including images and earlier attachments still in the request. The selected model must support the file type.

When you send a document, Astra uploads a copy to the OpenAI Files API and passes its file ID to the Responses API. Removing a local copy does not delete a file already uploaded to OpenAI.

## Attach an MP3

Select `gpt-6.3-astra` on the official OpenAI API for every profile in the chat. Tap the **document icon**, choose one MP3 and check its name, duration and size. You can remove it before sending. Astra accepts up to **5 minutes and 15 MiB** per message; the combined attachment limit above still applies. Use the picker, not Android Share. There is no microphone, playback or separate transcription service.

- **This reply only.** Astra keeps the recording locally with the message. The model can use it across tool rounds in that reply. Later messages and manual compaction can use the text of the exchange but do not automatically include the recording. Attach it again to ask about the sound. Retrying the original message can send the audio again.
- **When you send**, Astra uses the Files API and passes the file ID as [audio input](https://developers.openai.com/api/docs/guides/audio-understanding/) to the Responses API. Astra requests expiration 24 hours after upload. This applies to the uploaded file, not the local copy or the provider's separate response retention policy.
- **Usage and cost.** The meter estimates around 600 context tokens per minute of audio. This is not a billing estimate. Audio and additional rounds may incur charges; Astra keeps reported usage but omits the USD estimate for replies with audio.

## Other features

- Customize the system prompt and sampling settings where supported.
- Use dark mode, dynamic colors, and per-app language settings on Android 13 or newer.
- Assign optional tools per profile: web search via Firecrawl, Perplexity, or Exa, URL reading, and MCP servers over Streamable HTTP.
- Follow tool calls, review saved traces, and cancel active runs. Tools are off until assigned.

## Agent limits

Open **Settings → Tools → Agent limits** to adjust the limits for new runs. Defaults: 32 model rounds (including the final answer), 128 tool calls, 4 concurrent calls, 30 minutes per run, 120 seconds per tool and 256 KiB per tool result. Higher limits may increase API costs and memory use. These limits govern the app-managed loop, not tools executed internally by providers. Network and provider limits may be lower.

The model can request several calls in a single round even when concurrency is set to one. With that setting, Astra runs one call at a time per run and shows the others as queued. The trace saves each result as it arrives, without waiting for the whole batch. Stopping a reply keeps saved results but does not undo remote operations or confirm the outcome of a call interrupted in progress.

If streamed function arguments disagree on the official OpenAI API, Astra stops before running any app-managed tools in that round, even with resumable replies enabled. **Before retrying a write, check the remote service.** Earlier rounds may have already made changes, and a manual retry starts a new run.

During one reply, Astra blocks repeated MCP call IDs on official OpenAI and checks for duplicate operations even after compaction. Known reads can refresh with a new ID. Unknown MCP tools are treated as possible writes, so an intentional identical call may also be blocked. A blocked call does not tell you whether the earlier request succeeded. Different arguments, other tools or a new run can still cause the same remote change.

## Long chats and agent errors

To compact a saved conversation manually, open its context settings and tap the compaction button once. A spinner and status text stay visible in that chat while compaction runs, even if you leave and return. Wait for the current reply or compaction to finish before starting another manual compaction in the same chat. Other chats remain available.

Automatic and manual compaction shorten the context sent to the model, not the conversation saved on your device. Before a run, Astra keeps the current request intact and budgets recent turns together with their tool results. If compaction occurs after a tool round, Astra includes the task in the checkpoint source rather than appending the original command as a new request. The fresh session receives a continuation instruction, the current attachments, operation statuses and any exchanges not covered by the checkpoint. This does not guarantee that a model will never request the same action again.

For later replies, Astra derives a short record from saved tool traces for the selected profile and answer revisions. It can include tool names, operation IDs, repository and file names, revisions, pull request numbers and check results, not full historical arguments, source files or logs. The record uses at most 4,096 estimated tokens and less on small models. Unconfirmed changes take priority. Check the local trace and verify the remote state when details are missing. Live tool results and code included in chat messages are separate from this limit.

Astra uses [OpenAI standalone compaction](https://developers.openai.com/api/docs/guides/compaction/) on eligible requests and keeps the complete returned window. When native compaction is unavailable or unusable, the same profile can summarize history in batches without tools or Web Search. Auxiliary requests can cost extra. Local token estimates are approximate. If compaction fails, the original chat and last valid checkpoint are kept.

Open **Settings → App → Agent errors** to copy one diagnostic or clear the log. Astra keeps up to 10 recent entries (512 characters each) on this device, outside Android backups. Entries include time, build and an error code. OpenAI function validation and compaction errors include technical details such as argument sizes, replacement character counts, compaction mode, native outcome and token estimates. A recovered native failure means the text fallback succeeded.

If a reply stops, the same log can show a final HTTP status, a timeout category, an agent limit or why OpenAI streaming could not resume. The resume entry includes the last failure category, resume attempt count and whether the stream had produced output events. It does not identify the underlying cause of a network interruption. Successful reconnections and manual stops do not add generation errors. Entries exclude messages, tool names, arguments, file contents, credentials, response IDs and raw server or exception text. Astra does not upload the log.

## Privacy

Astra stores chat history locally. Hosted chats send messages and relevant attachments to the providers you select. Assigned tools may receive data needed to perform their tasks. Credentials are encrypted using Android Keystore and excluded from backup and export.

Opening a profile's Tools dialog may contact every saved MCP server for discovery, including servers not assigned to that profile. Requests may include the server's bearer or OAuth credential.

See [Agent tools, privacy, and security](docs/agent-tools.md) for details.

## Screenshots

These screenshots show the original GPT Mobile interface. Astra's controls may differ.

![GPT Mobile chat and settings screens](./images/screenshots.webp)

## Contributing

Pull requests are welcome. Please describe how to reproduce bugs and include the Android version, app build, and provider. Remove API keys, private messages, and sensitive file contents from logs and screenshots.

## License

See [LICENSE](./LICENSE) for details.
