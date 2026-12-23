# Variables

Variables remember values for later — in the same line, in your next line, even after a restart. This page covers
setting and reading them, your own set versus the global one, `$?`, `$( … )`, which puts one command's result
inside another, math with `$(( … ))`, and tests with `[ … ]`.

## Set and read

`name=value` sets a variable; `$name` (or `${name}`) reads it.

**Give it a try!**

```text
/sh x=5 ; echo x is $x
/sh echo it is still $x
```

Variables last: the second line still knows `x`.

## Your set and the global set

There are two sets of variables. When you type a chain yourself, a plain `x` means *your own* variable (falling back
to the global one if you don't have it). `my.x` always means yours and `global.x` always means the shared one.
Writing the global set needs operator permission.

**Give it a try!**

```text
/sh global.motd=welcome ; echo $global.motd
```

In functions, command blocks, the console and `execute as … run sh`, a plain `x` means the global variable; a
player's own set is reached only as `my.x` there.

## Did it work? `$?`

`$?` is `0` if the previous command succeeded and `1` if it failed — handy after something that fails quietly, like
a `grep` that finds nothing.

**Give it a try!**

```text
/sh echo hi | grep nope ; echo the last status was $?
```

## A command's result inside another: `$( … )`

`$( … )` runs a chain and puts its result right there in the line, the same value a [pipe](04-pipes-and-builtins.md)
would pass on.

**Give it a try!**

```text
/sh echo this world is $(time query gametime) ticks old
```

## Math: `$(( … ))`

`$(( … ))` works out a sum and puts the answer in the line. Inside it you can use `+`, `-`, `*`, `/`, `%` (the
remainder), `**` (powers) and parentheses, and a variable's name works with or without its `$`.

**Give it a try!**

```text
/sh echo 7 times 6 is $(( 7 * 6 ))
/sh n=0 ; n=$(( n + 1 )) ; n=$(( n + 1 )) ; echo n is now $n
```

The second line is a counter: each `n=$(( n + 1 ))` adds one, so it ends with `n is now 2`.

Math works on whole numbers, as in bash: `$(( 7 / 2 ))` is `3`. A value with a decimal part, like a position from
`data get`, is rounded down to the block it's in, so `12.7` counts as `12` and `-0.5` as `-1`. Numbers you write
yourself must be whole.

**Give it a try!**

```text
/sh echo the block under your feet is at y $(( $(data get entity @s Pos[1]) - 1 ))
```

Comparisons (`<`, `<=`, `>`, `>=`, `==` and `!=`) give `1` for yes and `0` for no, and `&&`, `||`, `!` and
`a ? b : c` work as in bash. Two things bash lets slide are errors here: a variable that isn't set, and a value that
isn't a number.

`$((` is math when the `(` after `$(` closes right before the last `)`. So math that starts with brackets needs
them inside the outer pair, `$(( (x + 1) * 2 ))`, not `$((x + 1) * 2)`. And a `$( … )` that starts with a group needs
a space after `$(`: `$( (a ; b) | c )`.

## Tests: `[ … ]`

`[ … ]` checks something and quietly succeeds or fails, so `&&` and `||` can act on it. Put spaces after `[`, before
`]` and between every word.

**Give it a try!**

```text
/sh x=5 ; [ $x -gt 3 ] && echo big || echo small
/sh [ 2 -gt 3 ] ; echo the test said $?
```

A false test prints nothing: the second line only shows `the test said 1`.

| Test | True when |
|---|---|
| `[ A = B ]`, `[ A != B ]` | the texts are the same / different (capitals matter) |
| `[ A -eq B ]`, `-ne`, `-lt`, `-le`, `-gt`, `-ge` | the numbers are equal, not equal, less, less or equal, greater, greater or equal |
| `[ -z A ]`, `[ -n A ]` | A is empty / not empty |
| `[ -v name ]` | the variable is set |
| `[ ! … ]` | the test after `!` is false |

Numbers and text are compared differently, as in bash: use `-lt` and `-gt` for numbers. `<` and `>` are refused,
because in bash they compare text, a classic trap. Numbers in a test may have decimals, and are compared exactly. To
check two things, join tests with `&&` or `||`: `[ $x -gt 0 ] && [ $x -lt 10 ]`.

`[ -v … ]` is handy because reading a variable that isn't set is an error:

**Give it a try!**

```text
/sh [ -v visits ] || visits=0 ; visits=$(( visits + 1 )) ; echo you ran this $visits times
```

Run it again and the number goes up.

When there's more than one command to choose between, `if` reads better than `&&` and `||`: see
[If and loops](14-if-and-loops.md).

A value always counts as one word, even with spaces in it or when it's empty, and never as part of the test itself:
if `$name` holds `-n` or `!`, it's just text being compared. `test` is one of Minecraft's own commands, so BashCraft
uses only the `[ … ]` form.

## Quotes

Variables are filled in inside `"…"` but not inside `'…'`.

**Give it a try!**

```text
/sh echo '$x stays as text'
```

## Unset

`unset x` removes a variable. Reading a variable that isn't set doesn't quietly leave a blank — the command fails, so
you notice.

**Give it a try!**
<!-- try: errors expected -->
```text
/sh x=5 ; echo $x ; unset x ; echo $x
```

You'll see `5`, then `[4] $x is not set`: the fourth command, the last `echo`, failed because `x` is gone.

## Rules and limits

- Up to 256 variables per set; names up to 64 characters (letters, digits and `_`, not starting with a digit);
  values up to 1024 characters; at most 256 `$` references and 32767 characters in one expanded command.
- An unset variable makes its command fail with `$name is not set`.
- `\$` is a literal `$`.
- Variables live in command storage `bashcraft:vars` (`global` and `players.<uuid>`), so datapacks can read and write
  them with `/data`. Only string values are read; other data a datapack keeps there is left alone.
- Anyone can read the global set with `echo $global.x` — don't keep secrets there.
- In functions, command blocks, the console and `execute as … run sh`, values a player controls must be one plain
  word or only numbers and coordinates, or the command is refused. See [For server admins](10-server-admins.md).
- Math uses whole numbers from -9223372036854775808 to 9223372036854775807; going past them, or dividing by zero,
  is an error. Parentheses and `$(( … ))` inside `$(( … ))` nest up to 32 levels.
- In function macro lines (`$…`), vanilla owns `$(name)`, so BashCraft's `$( … )` and `$(( … ))` can't be used there.
- Inside chains, `echo`, `unset`, `grep`, `store` and `each` are always BashCraft's, even if another mod has commands
  with those names.

---

← [Previous: Chains and groups](02-chains-and-groups.md) · [Guide index](README.md) · [Next: Pipes and builtins](04-pipes-and-builtins.md) →
