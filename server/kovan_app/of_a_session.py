"""What belongs to one session of an agent and to nobody else.

Claude Code and Codex give names of their session to the programs that they start. The host forgets them once, before it does
anything, so a new agent begins with a session of its own. A value is never said."""

from __future__ import annotations

import os
from collections.abc import MutableMapping

# The three lists are the same as in src/of_a_session.rs of kovan-z. Taken away by name and not by the beginning of a name:
# CLAUDE_CODE_EFFORT_LEVEL, CLAUDE_CONFIG_DIR, CODEX_HOME and others are settings of the person, and CODEX_SANDBOX says what is
# true for whoever is started from there.
NAMES = (
    "AI_AGENT", "CLAUDECODE", "CLAUDE_BG_CLAIM_AUTH", "CLAUDE_BG_PTY_AUTH", "CLAUDE_BG_RV_AUTH", "CLAUDE_BG_SESSION_CREDENTIAL",
    "CLAUDE_CODE_BRIDGE_SESSION_ID", "CLAUDE_CODE_CHILD_NOTES_DIR", "CLAUDE_CODE_CHILD_SESSION", "CLAUDE_CODE_CLOUD_SESSION_ID",
    "CLAUDE_CODE_ENTRYPOINT", "CLAUDE_CODE_EXECPATH", "CLAUDE_CODE_HOST_SESSION_ID", "CLAUDE_CODE_MESSAGING_SOCKET",
    "CLAUDE_CODE_MESSAGING_TOKEN", "CLAUDE_CODE_REMOTE_SESSION_ID", "CLAUDE_CODE_SESSION_ACCESS_TOKEN",
    "CLAUDE_CODE_SESSION_ATTENDED", "CLAUDE_CODE_SESSION_ID", "CLAUDE_CODE_SESSION_IDENTITY_TOKEN", "CLAUDE_EFFORT",
    "CLAUDE_ENV_FILE", "CLAUDE_PID", "CLAUDE_PROJECT_DIR", "CODEX_CI", "CODEX_PERMISSION_PROFILE", "CODEX_SESSION_ID",
    "CODEX_THREAD_ID", "CODEX_TOOL_CALL_ID", "CODEX_VERSION",
)
# The person's own, though they sound like the others.
OF_THE_PERSON = ("CLAUDE_CODE_OAUTH_REFRESH_TOKEN", "CLAUDE_CODE_OAUTH_TOKEN", "CODEX_ACCESS_TOKEN")
# A name that ends like this and is on neither list is said once, so that somebody looks at it. It stays.
ENDS = (
    "_AUTH", "_CREDENTIAL", "_CREDS_FILE", "_DESCRIPTOR", "_SESSION_ID", "_SESSION_UUID", "_SOCKET", "_THREAD_ID", "_TOKEN",
    "_TOKENS_PATH", "_TOKEN_FILE",
)


def leave_behind(its: MutableMapping[str, str] = os.environ) -> list[str]:
    """Takes them away. Names that sound like those of a session and are not known here come back: a newer agent may have
    brought them."""
    for name in NAMES:
        its.pop(name, None)
    if its.get("GIT_EDITOR") == "true":   # an agent's word, so that git asks her nothing; a person writes with an editor
        del its["GIT_EDITOR"]
    return sorted(name for name in its if name.startswith(("CLAUDE", "CODEX")) and name.endswith(ENDS) and name not in OF_THE_PERSON
                  and name.isascii() and name.replace("_", "").isalnum())
