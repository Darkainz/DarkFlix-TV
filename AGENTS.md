# Repository workflow

Before any task that edits files, verify the current worktree with `git branch --show-current` and `git status --short`, inspect existing changes with `git diff` and `git diff --cached`, and confirm the task is on an appropriate isolated branch or worktree. Preserve unrelated dirty changes; do not overwrite or revert them.
