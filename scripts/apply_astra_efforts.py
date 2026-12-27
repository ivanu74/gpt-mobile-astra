"""Apply the Astra effort changes to the five existing Kotlin sources once."""
from pathlib import Path

root = Path('app/src/main/kotlin/dev/chungjungsoo/gptmobile')
model = root / 'data/model'
ui = root / 'presentation/ui'
enum = model / 'ThinkingEffort.kt'
policy = model / 'ThinkingEffortPolicy.kt'
chat = ui / 'chat/ThinkingEffortControl.kt'
screen = ui / 'setting/PlatformSettingScreen.kt'
dialogs = ui / 'setting/PlatformSettingDialogs.kt'
files = {p: p.read_text(encoding='utf-8') for p in (enum, policy, chat, screen, dialogs)}


def edit(path, old, new, count=1):
    if files[path].count(old) != count:
        raise SystemExit(f'Unexpected source in {path}: {old!r}; no files changed')
    files[path] = files[path].replace(old, new)


edit(enum, '    MAX("max");', '    XHIGH("xhigh"),\n    MAX("max");')
edit(policy, 'return platform.copy(thinkingEffort = override.storageValue)',
     '''return platform.copy(thinkingEffort = override.storageValue).also {
        it.omitThinkingEffort = platform.omitThinkingEffort
    }''')
edit(policy, 'parseSupportedEffortOverride(platform.supportedEffortLevels)', 'effectiveEffortOverride(platform)')
edit(policy, '    return offered.minWith(', '''    // Preserve the original distances for models without the extra step.
    val scale = if (stored == ThinkingEffort.XHIGH || ThinkingEffort.XHIGH in offered) ThinkingEffort.entries else legacyEfforts
    val position = scale.indexOf(stored)
    return offered.minWith(''')
edit(policy, 'effort.ordinal - stored.ordinal', 'scale.indexOf(effort) - position')
edit(policy, '    val effectiveBases = active.map', '''    val storedBases = active.map { ThinkingEffort.fromStorage(it.thinkingEffort) }.distinct()
    val effectiveBases = active.map''')
edit(policy, 'storedEffort = effectiveBases.singleOrNull()', 'storedEffort = storedBases.singleOrNull()')
edit(policy, 'ThinkingEffort.HIGH -> "high"', 'ThinkingEffort.HIGH, ThinkingEffort.XHIGH -> "high"')
edit(policy, 'ThinkingEffort.HIGH -> 16_', 'ThinkingEffort.HIGH, ThinkingEffort.XHIGH -> 16_', 2)
edit(policy, 'ThinkingEffort.HIGH, ThinkingEffort.MAX ->', 'ThinkingEffort.HIGH, ThinkingEffort.XHIGH, ThinkingEffort.MAX ->')
edit(policy, '        ThinkingEffort.MAX -> listOf("max",', '''        ThinkingEffort.XHIGH -> listOf("xhigh", "high", "max", "medium", "low")
        ThinkingEffort.MAX -> listOf("max",''')
edit(policy, '    val wire = openAiSupportedEfforts(model)', '''    if (usesAstraEfforts(ClientType.OPENAI, model)) return astraEfforts
    val wire = openAiSupportedEfforts(model)''')
edit(policy, '            ThinkingEffort.MAX -> "max" in wire', '''            ThinkingEffort.XHIGH -> false
            ThinkingEffort.MAX -> "max" in wire''')
edit(policy, 'return ThinkingEffort.entries\n', 'return legacyEfforts\n', 2)
edit(policy, '    if (normalized.contains("gpt-5.2-pro"))', '''    if (usesAstraEfforts(ClientType.OPENAI, model)) return OPENAI_MAX_EFFORTS
    if (normalized.contains("gpt-5.2-pro"))''')
for path in (screen, dialogs, chat):
    suffix = '' if path == screen else '_description'
    high = f'    ThinkingEffort.HIGH -> stringResource(R.string.thinking_effort_high{suffix})'
    edit(path, high, high + '\n' + high.replace('HIGH', 'XHIGH').replace('_high', '_xhigh'))
for path in (screen, dialogs):
    prefix = 'import dev.chungjungsoo.gptmobile.data.model.'
    edit(path, prefix + 'parseSupportedEffortOverride\n', '')
    imports = prefix + 'effectiveEffortOverride\n'
    if path == dialogs:
        imports += prefix + 'effortOverrideChoices\n'
    edit(path, prefix + 'nearestThinkingEffort', imports + prefix + 'nearestThinkingEffort')
    edit(path, 'parseSupportedEffortOverride(platform.supportedEffortLevels)', 'effectiveEffortOverride(platform)')
edit(dialogs, 'ThinkingEffort.entries.forEach { effort ->', 'effortOverrideChoices(platform).forEach { effort ->')
edit(dialogs, 'mutableStateOf(platform.supportedEffortLevels == null)', 'mutableStateOf(effectiveEffortOverride(platform) == null)')
for path, source in files.items():
    path.write_text(source, encoding='utf-8')
    print(path)
