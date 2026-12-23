# Changelog

## Unreleased

**Math and tests**
- `$(( … ))` arithmetic on whole numbers: `+ - * / % **`, comparisons, `&&`, `||`, `? :` and parentheses. Variable
  names work with or without `$`; a decimal value, like a position, is rounded down to its block.
- `[ … ]` tests: `=`, `!=`, `-eq`, `-ne`, `-lt`, `-le`, `-gt`, `-ge`, `-z`, `-n`, `-v` and `!`. A false test is
  quiet, so `&&`, `||` and `$?` act on it.
- A `$( … )` that is one group written without a space, like `$((a ; b))`, now reads as math. Write
  `$( (a ; b) )` for the group.

**If and loops**
- `if … ; then … ; elif … ; else … ; fi`, `for NAME in … ; do … ; done`, `while` and `until`, in `/sh` lines, aliases
  and `$( … )`. A loop can `sleep`, and then waits like any timer.
- `for` goes through words, lists like `$(list)`, and counts with `{1..5}` or `{5..1}`.
- As the test of an `if`, `while` or `until`, `/execute if` doesn't print "Test passed" or "Test failed".
- `if`, `then`, `elif`, `else`, `fi`, `for`, `while`, `until`, `do` and `done` are now BashCraft's words in `/sh`: an
  alias with one of those names no longer runs. Remove it with `unalias` and pick another name.

## 1.0.0 — first release

**Chains**
- `&&`, `||` and `;` with bash's rules; groups `( … )` that nest; quotes and `\` escapes.
- `[n]` numbers on errors, so you can tell which command in a chain failed.
- Chains in chat, the console, command blocks and function files; `/sh` reports the chain's result to command blocks
  and `/execute store`.
- Transparent mode: chains typed without `/sh`, when every command after an operator starts with `/`.

**Pipes**
- `|` passes coordinates, numbers or text to the next command, appended or placed with `{x} {y} {z} {value} {result}`.
- `grep`, `each`, `store` and `surface`; real lists from `/list`, `/tag … list`, `/team list`,
  `/scoreboard players list` and NBT lists.

**Variables**
- `x=…`, `$x`, `${x}`; your own set and the global set (`my.`, `global.`); `$?`; `$( … )`; `unset`; `echo`.
- Kept in command storage `bashcraft:vars`, shared with datapacks.

**Aliases and history**
- `alias NAME = BODY` with `$1`…`$9`, `$@`, `$#` and `${N:-default}`; global aliases for operators; `unalias`.
- `!!`, `!PREFIX` and `history` for the lines you type.

**Time**
- `sleep` with `/schedule`'s units; `&` for parts of a chain that wait on their own; `jobs` and `kill %N`.

**Client companion (optional)**
- Chat-box colours for chains, BashCraft error hints, tab completion inside chains and command blocks, alias names.

**Safety**
- Chains never grant permissions; chat commands are refused inside typed `/sh` lines; values players control must be
  plain in trusted chains; limits on chain length, nesting, commands, sleeps and waiting chains, all configurable.
