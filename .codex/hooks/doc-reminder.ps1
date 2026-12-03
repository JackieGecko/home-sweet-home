try {
    $payload = [Console]::In.ReadToEnd() | ConvertFrom-Json -ErrorAction Stop
} catch {
    exit 0
}

$headers = [regex]::Matches([string]$payload.tool_input.command,
    '(?m)^\*\*\* (?:Add File: |Update File: |Delete File: |Move to: )([^\r\n]+)')
$files = @($headers | ForEach-Object { $_.Groups[1].Value } |
    Where-Object { $_ -notmatch '\.md$' } | Select-Object -Unique)
if ($files.Count -eq 0) { exit 0 }

@{
    hookSpecificOutput = @{
        hookEventName = 'PostToolUse'
        additionalContext = "Check whether these edits affect README.md, NOTES.md or AGENTS.md: $($files -join ', '). If documented behavior has changed or a detail is worth recording, suggest a specific documentation diff."
    }
} | ConvertTo-Json -Compress
