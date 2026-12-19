# Optional automation assistant

The application model creates the assistant on first use. Its private encrypted preferences are separate from rules and backup exports. Requests use fixed provider routes or a user-specified base. No redirects are followed. HTTP is scoped to loopback Ollama. No assistant listener runs in the automation service.

The editor consumes a proposed Automation in draft mode. The response parser limits nesting, decodes known trigger and condition types and excludes app-owned identity fields. Approval checks required settings, state feedback and conflicts. The repository rechecks revisions before an atomic mutation. The assistant never runs actions directly. Provider scope and language compliance also depend on model behavior.
