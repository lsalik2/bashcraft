# If and loops

`if` picks which commands to run, and `for`, `while` and `until` run them again and again. They're written as in
bash, inside `/sh`. This page builds on [variables and tests](03-variables.md) and [`sleep`](06-time.md).

## Choose with `if`

`if TEST ; then COMMANDS ; fi` runs the commands only if the test worked. `else` is what to do otherwise, and `elif`
tries another test first.

**Give it a try!**

```text
/sh x=5 ; if [ $x -gt 3 ] ; then echo big ; else echo small ; fi
/sh x=2 ; if [ $x -gt 3 ] ; then echo big ; elif [ $x -gt 1 ] ; then echo medium ; else echo small ; fi
```

You'll see `big`, then `medium`. Mind the `;` before `then`, `elif`, `else` and `fi`: those words only count where a
command could start.

The test can be any command, not just `[ … ]`. Minecraft's own `/execute if` fits well, and here it doesn't print its
usual "Test passed" or "Test failed":

**Give it a try!**

```text
/sh if execute if block ~ ~-1 ~ minecraft:air ; then echo you are in the air ; else echo solid ground ; fi
```

Leave out its `run` part here: with one, Minecraft doesn't say whether the condition was true, and `if` always takes
`then`.

## Go through a list with `for`

`for NAME in WORDS ; do COMMANDS ; done` runs the commands once for each word, with the word in `$NAME`.

**Give it a try!**

```text
/sh for food in apple golden_apple melon_slice ; do give @s minecraft:$food ; done
/sh for p in $(list) ; do echo hello $p ; done
```

The second line greets everyone online. Lists like the ones from `/list` or `/tag … list` give one word per item, and
a single piece of text splits at its spaces. Put quotes around a word to keep its spaces: `for name in "Big Bob" Alex`.

## Count with `{1..5}`

`{A..B}` stands for every whole number from A to B, up or down.

**Give it a try!**

```text
/sh for i in {1..5} ; do setblock ~$i ~ ~ minecraft:gold_block ; done
/sh for i in {3..1} ; do echo $i ; sleep 1s ; done ; echo Go!
```

The first line lays a row of gold beside you, and the second is a countdown. Variables work in there too, as in
`{1..$n}`.

## Repeat with `while` and `until`

`while TEST ; do COMMANDS ; done` repeats as long as the test works. `until` repeats as long as it *doesn't*.

**Give it a try!**

```text
/sh n=3 ; while [ $n -gt 0 ] ; do echo $n to go ; n=$(( n - 1 )) ; done
```

With a `sleep` inside, a loop can wait for something. This one checks once a second for a pig near you; the next line
brings one:

**Give it a try!**

```text
/sh until execute if entity @e[type=minecraft:pig,distance=..8] ; do sleep 1s ; done ; echo a pig is here!
/summon minecraft:pig ~ ~ ~2
```

## Loops that never end

`[ 1 ]` is always true, so `while [ 1 ]` goes on until you stop it. Give such a loop a `sleep`. It then waits like any
[timer](06-time.md): `jobs` lists it and `kill` ends it.

**Give it a try!**

```text
/sh while [ 1 ] ; do effect give @s minecraft:speed 3 ; sleep 2s ; done
/sh jobs
/sh kill %1
```

A loop without a `sleep` does all its work at once, so BashCraft stops it at the
[command limit](11-configuration.md) (256 by default) with `too many commands`.

## Loops of your own

An [alias](05-aliases-and-history.md) can hold a loop. Use `$1` or `$@` in it to say where the words you type go.

**Give it a try!**

```text
/sh alias count = 'for i in {1..$1} ; do echo $i ; done'
/sh count 3
```

## Rules and limits

- `if`, `then`, `elif`, `else`, `fi`, `for`, `while`, `until`, `do` and `done` are BashCraft's words where a command
  could start in a `/sh` line, an alias or `$( … )`. Write a slash for a command with such a name: `/done`.
- They need `/sh`: [chains without it](07-without-sh.md) don't have them.
- An `if` or a loop can go wherever a `( … )` group can, also inside another one, up to 16 deep. It counts as whatever
  the last command it ran did, and passes that on through a pipe. If there was nothing to run, it worked. To collect a
  value from every round, use [`each`](04-pipes-and-builtins.md).
- A value piped into an `if` or a `while` goes to its test. In a `for`, write `{value}` where it goes:
  `list | for p in {value} ; do … ; done`.
- A `for`'s words are worked out once, before it starts: at most 10000. Its variable is an ordinary one and keeps the
  last word. Loops that run at the same time should use different names, or they change each other's. For the same
  reason, `for p in a b ; do (sleep 1s ; echo $p) & done` prints `b` twice: by the time each part wakes, `p` is `b`.
- Every command a loop runs counts toward `maxTotalCommands`, and so does working out a `for`'s words. Loops that wait
  share the budget of your other waiting chains, and together the loops of one waiting chain can keep at most 32767
  characters of words (a range counts as you write it).
- A loop stops early when its test can't be run at all (a misspelt command, or `$x is not set`), and when a round ends
  with a command BashCraft can't run. A command that simply fails doesn't stop it.
- `sleep` can't be used in a loop inside a pipe, `$( … )` or `each`, as everywhere else.
- `break`, `continue` and `case` don't exist.

---

← [Previous: Troubleshooting](13-troubleshooting.md) · [Guide index](README.md)
