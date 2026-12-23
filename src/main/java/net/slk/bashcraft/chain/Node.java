package net.slk.bashcraft.chain;

import java.util.List;

/** A parsed chain (spec §4). The parser returns the smallest node: a lone command is a bare {@link Command}. */
public sealed interface Node {
    int commandCount();

    boolean containsGroup();

    /** One command: leading slash stripped, escapes resolved, quotes kept verbatim. */
    record Command(String text) implements Node {
        @Override
        public int commandCount() {
            return 1;
        }

        @Override
        public boolean containsGroup() {
            return false;
        }
    }

    /** Two or more stages joined by {@code |}; each stage is a Command or Group. */
    record Pipeline(List<Node> stages) implements Node {
        public Pipeline {
            stages = List.copyOf(stages);
        }

        @Override
        public int commandCount() {
            return stages.stream().mapToInt(Node::commandCount).sum();
        }

        @Override
        public boolean containsGroup() {
            return stages.stream().anyMatch(Node::containsGroup);
        }
    }

    /** Two or more items joined by {@code && || ;}, evaluated left to right; {@code joins.get(i)} sits between items i and i + 1. */
    record Sequence(List<Node> items, List<Operator> joins) implements Node {
        public Sequence {
            items = List.copyOf(items);
            joins = List.copyOf(joins);
            if (joins.size() != items.size() - 1) {
                throw new IllegalArgumentException("a sequence needs one fewer join than items");
            }
        }

        @Override
        public int commandCount() {
            return items.stream().mapToInt(Node::commandCount).sum();
        }

        @Override
        public boolean containsGroup() {
            return items.stream().anyMatch(Node::containsGroup);
        }
    }

    /** {@code ( … )}. */
    record Group(Node body) implements Node {
        @Override
        public int commandCount() {
            return body.commandCount();
        }

        @Override
        public boolean containsGroup() {
            return true;
        }
    }

    /** {@code body &}: if the body pauses, its waiting part goes on by itself and the chain carries on (spec C3 §3). */
    record Background(Node body) implements Node {
        @Override
        public int commandCount() {
            return body.commandCount();
        }

        @Override
        public boolean containsGroup() {
            return body.containsGroup();
        }
    }

    /** {@code if TEST ; then BODY}, one per {@code if} or {@code elif}. */
    record Branch(Node test, Node body) {}

    /** {@code if … ; then … ; elif … ; else … ; fi} (spec D2 §3); {@code otherwise} is null without an {@code else}. */
    record If(List<Branch> branches, Node otherwise) implements Node {
        public If {
            branches = List.copyOf(branches);
        }

        @Override
        public int commandCount() {
            return branches.stream().mapToInt(branch -> branch.test().commandCount() + branch.body().commandCount()).sum()
                    + (otherwise == null ? 0 : otherwise.commandCount());
        }

        @Override
        public boolean containsGroup() {
            return branches.stream().anyMatch(branch -> branch.test().containsGroup() || branch.body().containsGroup())
                    || (otherwise != null && otherwise.containsGroup());
        }
    }

    /** {@code for NAME in WORDS ; do BODY ; done}; the words count (and are numbered) as one command, but never run as one. */
    record For(String name, Command words, Node body) implements Node {
        @Override
        public int commandCount() {
            return 1 + body.commandCount();
        }

        @Override
        public boolean containsGroup() {
            return body.containsGroup();
        }
    }

    /** {@code while TEST ; do BODY ; done}, or {@code until}, which goes on as long as the test fails. */
    record While(Node test, Node body, boolean until) implements Node {
        @Override
        public int commandCount() {
            return test.commandCount() + body.commandCount();
        }

        @Override
        public boolean containsGroup() {
            return test.containsGroup() || body.containsGroup();
        }
    }
}
