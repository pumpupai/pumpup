#!/bin/bash

# Colors
CYAN='\033[36m' GREEN='\033[32m' YELLOW='\033[33m' MAGENTA='\033[35m' BLUE='\033[34m' RESET='\033[0m'

# Read and parse JSON input (single jq call for all values)
IFS=$'\t' read -r cwd project_dir model ctx_pct < <(
    jq -r '[
        .workspace.current_dir,
        .workspace.project_dir,
        .model.display_name,
        (.context_window.used_percentage // 0)
    ] | @tsv'
)

# Calculate relative path from project root
if [ "$cwd" = "$project_dir" ]; then
    display_path="${project_dir##*/}"
else
    display_path="${project_dir##*/}/${cwd#"$project_dir/"}"
fi

# Build output, starting with path
output="${CYAN}📁 ${display_path}${RESET}"

# Git branch (if in repo)
if branch=$(git branch --show-current 2>/dev/null) && [ -n "$branch" ]; then
    output+=" | ${GREEN}🌿 ${branch}${RESET}"
fi

# Worktree slot + the backend port it derives (branch alone doesn't identify the ports/Mongo DB)
if slot=$(git config --get pumpup.slot 2>/dev/null) && [ -n "$slot" ]; then
    output+=" | ${BLUE}⚙ slot ${slot} :$((8080 + slot))${RESET}"
fi

# current model
output+=" | ${YELLOW}🤖 ${model}${RESET}"

# Context percentage
output+=" | ${MAGENTA}📊 ${ctx_pct%.*}%${RESET}"

printf "%b" "$output"
