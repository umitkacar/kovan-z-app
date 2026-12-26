"""What git does not show when branches come together: one has changed a thing, and the other uses it as it was.

    python3 android/tools/calls.py          what cannot compile, one line for each; ends with 1 when there is something

It takes seconds and is no compiler. It finds
- a call of a function or a class of the app that leaves out an argument, has one too many or names one that is not there,
- the same for a function that a class or a function has for itself, where it is called in its own file by its name alone,
- a block behind a call whose last parameter is by now a number, a text or a yes or no,
- an argument that is a property of another type than the parameter (OldReading(reading.readAtMs) for a reading),
- a name that stands twice in one place, or in two files of a package,
- a function or a property on a thing (`pane.isAgent`) that stands in another package and has no import,
- a function of the app that is called by its name alone, stands in another package and has no import,
- a reference (`room::idOf`) to a function on a thing that stands inside a class,
- an import that leads nowhere or stands twice for two things, and a name without its import,
- a text, a drawing or another resource that is not there,
- and three things that compile. A question to Compose within brackets behind an "and" or an "or" (`a && (b || isLarge())`): on one of the
  ways the compiler writes no group for it, and each time the answer changes what is drawn next is thrown away and made anew. The same for
  `a?.let { textOf(it) } ?: if (b) textOf(1) else textOf(2)`, which is one group with an a and two without. And a
  reference (`::enters`) to a function inside a composable that reads one of its plain values: two such references are equal, whatever
  each has seen, so Compose may keep the first one for ever. And a value that stands below an `init` whose functions use it: the app falls
  as soon as such a thing is made.
It says nothing where it is not certain: not about a call on an object, or a name that can mean more than functions there."""
import re
import sys
from pathlib import Path
from typing import NamedTuple

ROOT = Path(__file__).resolve().parents[2]
SOURCE = "android/app/src"
APP = "io.github.umitkacar.kovanz"

OPEN, CLOSE = "([{", ")]}"
NAME = r"[A-Za-z_]\w*"
MODIFIERS = r"(?:(?:private|internal|public|protected|data|sealed|enum|annotation|abstract|open|value|inner|const|suspend|inline|noinline|crossinline|tailrec|operator|infix|override|final|lateinit|external|vararg|fun(?=\s+interface))\s+)*"
DECLARATION = re.compile(rf"(?<![\w.:@])(?P<mods>{MODIFIERS})(?P<kind>class|interface|object|typealias|fun|val|var)\b(?!\s*[:.(])\s*")
CALL = re.compile(rf"(?<![\w.@:$])(?P<name>{NAME})\s*(?:<[\w\s,.<>?*]*>)?(?=\()")
# Where something can begin or end: in code, and in a text.
IN_CODE, IN_TEXT = re.compile(r"[/\"'{}]"), re.compile(r'["$\\]')
LETTER = re.compile(r"'(?:\\u[0-9a-fA-F]{4}|\\.|[^'\\\n])'")
# Where the answer to `a && (` or `a || (` begins, and what makes a second choice of it.
SOMETIMES, CHOICE = re.compile(r"(?:&&|\|\||\?:)\s*!?\s*(?=\()"), re.compile(r"&&|\|\||\?:|\b(?:if|when)\b")
# A block behind a `?.`, then `?:` and one more choice. `?: textOf(1)` alone is none.
TWO_CHOICES = re.compile(r"\}\s*\?:\s*(?=(?:if|when)\b)")
COMPOSABLE = re.compile(rf"@Composable\b(?:\s+@[\w.:]+(?:\([^()]*\))?)*\s+{MODIFIERS}fun\s+(?:<[^=({{]*?>\s*)?(?:\w+(?:<[^()=]*?>)?\??\.)*(?P<name>{NAME})")
# Of Android's own: whatever is remembered or moves by itself, and what the page stands in.
THEIR_COMPOSABLE = re.compile(r"\b(?P<name>remember\w*|animate\w+AsState|collectAs\w+|Local[A-Z]\w*\.current|isSystemInDarkTheme|stringResource|pluralStringResource|stringArrayResource|painterResource)\b")
# These ask it at once and keep nothing.
AT_ONCE = {"let", "also", "map", "mapNotNull", "flatMap", "forEach", "filter", "filterNot", "first", "firstOrNull", "last", "lastOrNull", "any", "none", "all", "count", "partition", "associateBy", "associateWith", "groupBy", "sortedBy", "maxOfOrNull", "takeIf", "takeUnless", "removeAll"}
# A block behind one of these is done where it stands.
NOW = {"if", "else", "for", "while", "do", "when", "try", "catch", "finally", "->", "run", "apply", "with", "use", "synchronized", "runCatching", "repeat"}
# And a modifier of Compose itself is made anew for each new reference, whether it is equal or not.
MADE_ANEW = {"clickable", "onPreviewKeyEvent", "onKeyEvent"}
# In the block behind one of these a name can belong to the thing before it.
IN_ANOTHER = re.compile(r"(?:\bwith\s*\([^{}]*\)|\.\s*(?:run|apply))\s*$")
# Functions that Kotlin knows without an import, and the two words of a property. A class can have its own beside them.
KOTLIN = {"get", "set", "check", "checkNotNull", "require", "requireNotNull", "error", "print", "println", "run", "with", "let", "also", "apply", "repeat", "lazy", "use", "synchronized",
          "runCatching", "maxOf", "minOf", "listOf", "setOf", "mapOf", "arrayOf", "sequence", "iterator", "to", "assert", "TODO"}
# Judged by a person: which function may be kept, and what it may read. Whatever it reads beside that is a fault again.
MAY_BE_KEPT = {
    # It leads only to the sounds of the app.
    "hive/ComputerHive.kt": {"open": {"enters"}},
    # A new choice begins at the names, so this page goes before anybody can write with it. The other two live longer than the page.
    "several/SeveralPage.kt": {"goesOn": {"choice", "focus", "place"}},
    # The tray of one agent, or of the new task of one computer: another one makes the page anew.
    "talk/ChosenFiles.kt": {"takes": {"photo", "place", "resolver", "scope"}},
    # Her field, and the way of her page to send: her room, the ear and the scope for the answers, all kept as long as the page.
    "talk/TalkField.kt": {"sends": {"mine", "send"}},
    # The room of one agent and her field, and the sentences, which are one thing for the whole app.
    "talk/TalkScreen.kt": {"writeCommand": {"room"}, "writeSentence": {"mine", "sentences"}},
    # The room of the tasks and its field: another computer makes the page anew.
    "tasks/TasksPage.kt": {"gives": {"give", "mine", "room"}},
}
# Kotlin knows these without an import.
BUILT_IN = {"Any", "Unit", "Nothing", "Array", "List", "Set", "Map", "Pair", "Triple", "Result"}
FINAL = {"Int", "Long", "Float", "Double", "Boolean", "String", "Char", "Byte", "Short"}
JAVA = {"Runnable", "Process", "Thread", "System", "Math", "Runtime", "ProcessBuilder", "StringBuilder", "Class", "Object", "Override", "Deprecated", "Void", "Character", "Integer", "ThreadLocal", "Number", "Comparable", "Iterable", "Enum", "Error", "Exception"}
# A class inside a class that a file inherits from comes without an import too.
INHERITED = {"Service"}


class Fault(NamedTuple):
    file: str
    line: int
    words: str


class Parameter(NamedTuple):
    name: str
    type: str
    has_default: bool
    is_many: bool


class Declaration(NamedTuple):
    file: "Kotlin"
    at: int
    kind: str                       # class, interface, object, typealias, fun, val or var
    name: str
    on: str                         # the receiver of an extension, else ""
    scope: int                      # 0: the file itself
    is_private: bool
    parameters: "list[Parameter] | None"
    body: int                       # of a class: where its { stands, else -1
    type: str                       # of a property, when it is written down
    above: "tuple[str, ...]"        # what a class comes from
    is_abstract: bool


def bare(text: str) -> str:
    """The code without its comments and words. Everything stays at its place, and code inside a text stays code."""
    out, i, n = list(text), 0, len(text)
    inside: list[int] = []          # the depth of { in each piece of code within a text

    def blank(a: int, b: int) -> None:
        for k in range(a, min(b, n)):
            if out[k] != "\n":
                out[k] = " "

    def text_from(i: int, quotes: str) -> int:
        """Behind the end of the text, or behind the ${ of the next piece of code."""
        while i < n:
            if text.startswith(quotes, i):
                # A text in three quotation marks can end with more of them.
                end = i + len(quotes)
                while len(quotes) == 3 and end < n and text[end] == '"':
                    end += 1
                blank(i, end)
                out[i] = '"'
                ends.pop()
                return end
            if text.startswith("${", i):
                blank(i, i + 1)
                inside.append(0)
                return i + 1
            if text[i] == "\\" and len(quotes) == 1:
                step = 2
            else:
                going = IN_TEXT.search(text, i + 1)
                step = (going.start() if going else n) - i
            blank(i, i + step)
            i += step
        return n

    ends: list[str] = []            # how each open text ends
    while going := IN_CODE.search(text, i):
        i = going.start()
        c = text[i]
        if text.startswith("//", i):
            end = text.find("\n", i)
            end = n if end < 0 else end
            blank(i, end)
            i = end
        elif text.startswith("/*", i):
            depth, k = 1, i + 2
            while k < n and depth:
                step = {"/*": 1, "*/": -1}.get(text[k:k + 2], 0)
                depth += step
                k += 2 if step else 1
            blank(i, k)
            i = k
        elif c == '"':
            ends.append('"""' if text.startswith('"""', i) else '"')
            start = i + len(ends[-1])
            blank(i + 1, start)
            i = text_from(start, ends[-1])
        elif c == "'" and (letter := LETTER.match(text, i)):
            blank(i, letter.end())
            out[i] = "0"
            i = letter.end()
        elif c == "{" and inside:
            inside[-1] += 1
            i += 1
        elif c == "}" and inside:
            inside[-1] -= 1
            i += 1
            if not inside[-1]:
                inside.pop()
                i = text_from(i, ends[-1])
        else:
            i += 1
    return "".join(out)


def closing(code: str, at: int) -> int:
    """Where the bracket at [at] is closed."""
    depth = 0
    for k in range(at, len(code)):
        if code[k] in OPEN:
            depth += 1
        elif code[k] in CLOSE:
            depth -= 1
            if not depth:
                return k
    return len(code)


def pieces(text: str, of_types: bool = False) -> list[str]:
    """Split at the commas. A < is a bracket in a type; in a call it is one where a call or a type can only go on so."""
    text = text.replace("->", "\0\0").replace("=>", "\0\0")
    if not of_types:
        text = re.sub(r"(?<=\w)<[\w\s,.<>?*]*>(?=\s*[({])", lambda m: m[0].replace(",", ";").replace("<", " ").replace(">", " "), text)
    out, depth, start = [], 0, 0
    for k, c in enumerate(text):
        if c in OPEN or of_types and c == "<":
            depth += 1
        elif c in CLOSE or of_types and c == ">":
            depth -= 1
        elif c == "," and not depth:
            out.append(text[start:k])
            start = k + 1
    out.append(text[start:])
    return [one.replace("\0\0", "->").strip() for one in out if one.strip()]


def parameter(text: str) -> Parameter | None:
    text = re.sub(r"^(?:@[\w.:]+(?:\([^()]*\))?\s*)+", "", text)
    found = re.match(rf"({MODIFIERS})(?:va[lr]\s+)?({NAME})\s*:\s*(.*)$", text, re.S)
    if not found:
        return None
    depth, default = 0, False
    kind = found[3].replace("->", "\0\0")
    for k, c in enumerate(kind):
        depth += (c in OPEN or c == "<") - (c in CLOSE or c == ">")
        if c == "=" and not depth:
            kind, default = kind[:k], True
            break
    return Parameter(found[2], kind.replace("\0\0", "->").strip(), default, "vararg" in found[1])


class Kotlin:
    def __init__(self, path: Path, root: Path):
        text = path.read_text(encoding="utf-8")
        self.name = str(path.relative_to(root))
        self.set = self.name.split("/")[3]     # main, test or androidTest
        self.code = bare(text)
        package = re.search(r"^package\s+([\w.]+)", self.code, re.M)
        self.package = package[1] if package else ""
        self.imports = [(m.start(), m[1], m[2]) for m in re.finditer(r"^import\s+([\w.]*\w(?:\.\*)?)(?:\s+as\s+(\w+))?", self.code, re.M)]
        self.body = re.sub(r"^(?:package|import)\b[^\n]*", lambda m: " " * len(m[0]), self.code, flags=re.M)
        self.scopes()
        self.declarations = list(self.declared())
        self.calls = list(CALL.finditer(self.body))
        self.own = {d.name for d in self.declarations if d.scope} | self.bound()

    def line(self, at: int) -> int:
        return self.code.count("\n", 0, at) + 1

    def scopes(self) -> None:
        """For each place the bracket around it: its number, 0 for the file."""
        self.around, self.kinds, self.starts = [0] * (len(self.body) + 1), {0: "{"}, {0: -1}
        stack, count = [0], 0
        for k, c in enumerate(self.body):
            if c in CLOSE and len(stack) > 1:
                stack.pop()
            self.around[k] = stack[-1]
            if c in OPEN:
                count += 1
                stack.append(count)
                self.kinds[count], self.starts[count] = c, k

    def bound(self) -> set[str]:
        """The parameters of functions and of lambdas, and what is taken apart."""
        groups = re.findall(r"\{\s*([\w\s,():<>?.]*?)->", self.body) + re.findall(r"va[lr]\s*\(([^)]*)\)", self.body) + re.findall(r"\bfor\s*\(([^)]*?)\bin\b", self.body)
        names = {name for group in groups for name in re.findall(NAME, group)}
        typed = re.findall(rf"({NAME})\s*:(?!:)(?=\s*([\w.]*))", self.body)
        # What could be called like a function: whatever is not known to be a number or a text.
        self.callable = names | {name for name, type_ in typed if type_ not in FINAL}
        return names | {name for name, _ in typed}

    def declared(self):
        for m in DECLARATION.finditer(self.body):
            kind, start = m["kind"], m.end()
            head = re.compile(rf"(?:<[^=({{]*?>\s*)?(?P<on>(?:\w+(?:<[^()=]*?>)?\??\.)*)(?P<name>{NAME})\s*(?:<[^={{]*?>)?\s*").match(self.body, start)
            if not head or kind == "object" and head["name"] in ("companion",):
                continue
            end, parameters, above, type_, opens = head.end(), None, (), "", -1
            tail = self.body[end:end + 400]
            if kind in ("class", "fun"):
                made = re.match(r"(?:@\w+\s*)*(?:(?:private|internal)\s+)?(?:constructor\s*)?(?=\()", tail)
                if made:
                    end += made.end()
                    stop = closing(self.body, end)
                    parameters = [parameter(one) for one in pieces(self.body[end + 1:stop], of_types=True)]
                    if None in parameters:
                        parameters = None
                    end = stop + 1
                elif kind == "class":
                    parameters = []
            if kind in ("class", "interface", "object"):
                rest = re.match(r"\s*:\s*([^{\n]*(?:\n\s+[^{\n]*)*)", self.body[end:end + 600])
                if rest:
                    end += rest.end()
                block = re.compile(r"\s*\{").match(self.body, end)
                opens = block.end() - 1 if block else -1
                above = tuple(re.match(r"[\w.]+", one)[0].split(".")[-1] for one in pieces(rest[1], of_types=True) if re.match(r"[\w.]+", one)) if rest else ()
            elif kind in ("val", "var"):
                typed = re.match(r"\s*:\s*([\w.]+(?:<[^=\n]*?>)?\??)", self.body[head.end():head.end() + 200])
                type_ = typed[1] if typed else ""
            yield Declaration(self, m.start(), kind, head["name"], head["on"].rstrip("."), self.around[m.start("kind")], "private" in m["mods"], parameters, opens, type_, above,
                              bool({"abstract", "sealed", "enum", "annotation"} & set(m["mods"].split())))


class Tree:
    def __init__(self, root: Path):
        self.root = root
        self.files = [Kotlin(p, root) for p in sorted((root / SOURCE).rglob("*.kt"))]
        self.packages = {file.package for file in self.files}
        self.top: dict[str, list[Declaration]] = {}
        self.everywhere: dict[str, list[Declaration]] = {}
        for file in self.files:
            for one in file.declarations:
                if one.kind in ("fun", "class"):
                    self.everywhere.setdefault(one.name, []).append(one)
                if not one.scope:
                    self.top.setdefault(one.name, []).append(one)

    def sees(self, file: Kotlin, name: str) -> list[Declaration]:
        """Everything of ours at the top of a file that [name] can mean in [file]."""
        led = {way for _, way, other in file.imports if (other or way.rsplit(".", 1)[-1]) == name}
        stars = {way[:-2] for _, way, _ in file.imports if way.endswith(".*")}
        return [d for d in self.top.get(name, []) if (d.file is file or not d.is_private) and d.file.set in ("main", file.set)
                and (d.file.package == file.package or d.file.package in stars or f"{d.file.package}.{name}" in led)]

    # ---- the calls

    def calls(self, file: Kotlin):
        # A class of another class, or of a library, can have the same name.
        elsewhere = {(other or way.rsplit(".", 1)[-1]) for _, way, other in file.imports if way.rsplit(".", 1)[0] not in self.packages}
        for m in file.calls:
            name = m["name"]
            if name in file.own or name in elsewhere or name not in self.top:
                continue
            before = file.body[:m.start()].rstrip()
            if re.search(r"\b(?:fun(?:\s*<[^<>]*(?:<[^<>]*>)?[^<>]*>)?|class|interface|object|constructor)$", before) or before.endswith("::"):
                continue
            could = self.sees(file, name)
            if not could or any(d.on or d.kind not in ("fun", "class") or d.parameters is None or d.is_abstract for d in could):
                continue
            opens = m.end()
            stop = closing(file.body, opens)
            given = pieces(file.body[opens + 1:stop])
            has_block = bool(re.match(r"[ \t]*(?:\w+@)?\{", file.body[stop + 1:stop + 40]))
            # A class can come from it: then its own body stands there.
            ways = [False] if before.endswith(":") else [True, False] if has_block and before.endswith(",") else [has_block]
            answers = [self.refuses(file, wanted, given, block) for d in could for wanted in self.makers(d) for block in ways]
            if all(answers):
                yield Fault(file.name, file.line(m.start()), f"{name}(): {answers[0]}; it stands in {could[0].file.name}:{could[0].file.line(could[0].at)}")

    def inside(self, file: Kotlin):
        """`missing(said)` for a function that stands in the same class, or around the call. It is a fault when no function of that name takes it."""
        elsewhere = {(other or way.rsplit(".", 1)[-1]) for _, way, other in file.imports if way.rsplit(".", 1)[0] not in self.packages}
        mine: dict[str, list[Declaration]] = {}
        for d in file.declarations:
            if d.kind == "fun":
                mine.setdefault(d.name, []).append(d)
        names = (mine.keys() & file.own) - elsewhere - KOTLIN - file.callable
        words = set(re.findall(NAME, file.body)) if names else set()
        # Those of another file that can be meant here: at the top of it, or in a class that this file speaks of.
        others = {name: [d for d in self.everywhere.get(name, []) if d.file is not file and d.file.set in ("main", file.set) and not d.is_private
                         and (not d.scope or words & {home.name for home in d.file.declarations if home.body >= 0 and d.file.starts[d.scope] == home.body})] for name in names}
        for m in file.calls:
            name = m["name"]
            if name not in names:
                continue
            before = file.body[max(0, m.start() - 200):m.start()].rstrip()
            if before.endswith("::") or re.search(r"\bfun(?:\s*<[^<>]*(?:<[^<>]*>)?[^<>]*>)?$", before):
                continue
            around = self.brackets(file, m.start())
            near = [d for d in mine[name] if d.scope in around or self.is_companion(file, d.scope) and file.around[file.starts[d.scope]] in around]
            # A block of another thing (`with(room) {`) can have the name from there.
            if not near or any(IN_ANOTHER.search(file.body[max(0, file.starts[one] - 200):file.starts[one]]) for one in around if one) or self.is_a_value(file, name, around):
                continue
            could = mine[name] + others[name]
            # What replaces another function has the defaults of that one, and does not say so.
            if any(d.kind != "fun" or d.parameters is None for d in could) or all("override" in file.body[d.at:d.at + 60].split("fun")[0] for d in near):
                continue
            opens = m.end()
            stop = closing(file.body, opens)
            has_block = bool(re.match(r"[ \t]*(?:\w+@)?\{", file.body[stop + 1:stop + 40]))
            given = pieces(file.body[opens + 1:stop])
            if all(self.refuses(file, d.parameters, given, has_block) for d in could):
                yield Fault(file.name, file.line(m.start()), f"{name}(): {self.refuses(file, near[0].parameters, given, has_block)}; it stands in line {file.line(near[0].at)}")

    @staticmethod
    def brackets(file: Kotlin, at: int) -> list[int]:
        """The numbers of all brackets around a place, the file itself last."""
        found = [file.around[at]]
        while found[-1]:
            found.append(file.around[file.starts[found[-1]]])
        return found

    @staticmethod
    def is_companion(file: Kotlin, scope: int) -> bool:
        return scope > 0 and bool(re.search(r"\bcompanion\s+object\b[^{}]*$", file.body[max(0, file.starts[scope] - 200):file.starts[scope]]))

    @staticmethod
    def is_a_value(file: Kotlin, name: str, around: list[int]) -> bool:
        """A value of this name that can be seen here, does not say its type and could be called."""
        return any(d.kind in ("val", "var") and d.name == name and d.scope in around and not d.type and not re.match(rf"[^\n=]*?{name}\s*=\s*(?:[-\d\"]|true\b|false\b)", file.body[d.at:d.at + 300]) for d in file.declarations)

    @staticmethod
    def makers(one: Declaration) -> list[list[Parameter]]:
        """What it can be called with: a class can have more than one constructor."""
        found = [one.parameters]
        for m in re.finditer(r"\bconstructor\s*(?=\()", one.file.body) if one.body >= 0 else ():
            if one.file.starts[one.file.around[m.start()]] == one.body:
                found.append([p for p in map(parameter, pieces(one.file.body[m.end() + 1:closing(one.file.body, m.end())], of_types=True)) if p])
        return found

    def refuses(self, file: Kotlin, wanted: list[Parameter], given: list[str], block: bool) -> str | None:
        """Why a call with these arguments does not fit. None: it does, or nobody can say it here."""
        filled, names = set(), [p.name for p in wanted]
        place = 0
        for text in given:
            named = re.match(rf"({NAME})\s*=(?!=)\s*(.*)$", text, re.S)
            if named:
                if named[1] not in names:
                    return f"has no parameter {named[1]}"
                if named[1] in filled:
                    return f"{named[1]} is given twice"
                one, text = wanted[names.index(named[1])], named[2]
                # One with its name at its own place counts as the next one.
                place += place < len(wanted) and names[place] == named[1]
            elif place >= len(wanted):
                return f"takes {len(wanted)}, and gets more"
            else:
                one = wanted[place]
                place += not one.is_many
            filled.add(one.name)
            if wrong := self.mistakes(file, text, one):
                return wrong
        if block:
            if not wanted or names[-1] in filled and not wanted[-1].is_many:
                return "takes no block behind it"
            # It goes to the last one, also when one before it could take it.
            if wanted[-1].type.rstrip("?") in FINAL:
                return f"gives the block behind it to {names[-1]}, a {wanted[-1].type}"
            filled.add(names[-1])
        left = [p.name for p in wanted if p.name not in filled and not p.has_default and not p.is_many]
        return f"does not get {', '.join(left)}" if left else None

    # ---- the types, where they are written down

    def class_of(self, file: Kotlin, type_: str) -> Declaration | None:
        found = [d for d in self.sees(file, type_.rstrip("?")) if d.kind in ("class", "interface", "object")]
        return found[0] if len(found) == 1 else None

    def comes_from(self, one: Declaration, name: str, depth: int = 0) -> bool:
        return one.name == name or depth < 8 and any(self.comes_from(up, name, depth + 1) for above in one.above if (up := self.class_of(one.file, above)))

    def mistakes(self, file: Kotlin, text: str, wanted: Parameter) -> str | None:
        """For something.property alone, where the type of both is written down and each has one meaning."""
        found = re.fullmatch(rf"({NAME})\.({NAME})", text)
        if not found or wanted.is_many:
            return None
        types = {t.strip() for t in re.findall(rf"\b{found[1]}\s*:\s*({NAME}\??)(?=\s*[,)=\n{{])", file.body)}
        if len(types) != 1 or re.search(rf"\b(?:val|var)\s+{found[1]}\s*(?:=|by\b)|[{{,(]\s*{found[1]}\s*(?:,[^{{}}()]*)?->", file.body):
            return None
        holder = self.class_of(file, types.pop())
        if holder is None:
            return None
        type_ = self.property(holder, found[2]).rstrip("?")
        goal = wanted.type.rstrip("?")
        ours = self.top.get(goal, [])
        if not type_ or not re.fullmatch(NAME, goal) or goal not in FINAL and not (len(ours) == 1 and ours[0].kind in ("class", "interface", "object")):
            return None
        own = self.class_of(holder.file, type_)
        if type_ == goal or type_ not in FINAL and own is None or own is not None and self.comes_from(own, goal):
            return None
        return f"{wanted.name} is a {goal}, and {text} is a {type_}"

    def property(self, holder: Declaration, name: str) -> str:
        """Its type, when it is written down once. A property of the head of a class or of its body."""
        for one in holder.parameters or []:
            if one.name == name:
                return one.type
        found = [d.type for d in holder.file.declarations if d.name == name and d.kind in ("val", "var") and not d.on and holder.body >= 0 and holder.file.starts[d.scope] == holder.body]
        return found[0] if len(found) == 1 else ""

    # ---- the names

    def twice(self):
        for file in self.files:
            seen: dict[tuple, int] = {}
            heads = {d.body: d for d in file.declarations if d.kind == "class" and d.parameters and d.body >= 0}
            for d in file.declarations:
                if file.kinds[d.scope] != "{":
                    continue
                kinds = "fun" if d.kind == "fun" else "val" if d.kind in ("val", "var") else "class"
                if kinds == "fun" and d.parameters is None:
                    continue
                key = (d.scope, kinds, d.on, d.name, *((p.type for p in d.parameters) if kinds == "fun" else ()))
                head = heads.get(file.starts[d.scope])
                if kinds == "val" and not d.on and head and re.search(rf"\b(?:val|var)\s+{d.name}\s*:", file.body[head.at:file.starts[d.scope]]):
                    seen.setdefault(key, head.at)
                if key in seen:
                    yield Fault(file.name, file.line(d.at), f"{d.name} stands here a second time; the first is in line {file.line(seen[key])}")
                seen.setdefault(key, d.at)
        for name, all_ in self.top.items():
            seen = {}
            for d in all_:
                if d.kind == "fun" and d.parameters is None:
                    continue
                key = (d.file.package, "fun" if d.kind == "fun" else "val" if d.kind in ("val", "var") else "class", d.on, *((p.type for p in d.parameters) if d.kind == "fun" else ()))
                for other in seen.get(key, []):
                    # Two private ones do not see each other. One alone sees the other, and two classes have one name in the package.
                    if other.file is not d.file and other.file.set == d.file.set and (key[1] == "class" or not (d.is_private and other.is_private)):
                        yield Fault(d.file.name, d.file.line(d.at), f"{name} stands in {other.file.name}:{other.file.line(other.at)} too")
                seen.setdefault(key, []).append(d)

    def imported(self):
        packages: dict[str, set[str]] = {}
        for file in self.files:
            packages.setdefault(file.package, set()).update(d.name for d in file.declarations if not d.scope)
        others: dict[str, set[str]] = {}
        for file in self.files:
            for _, way, other in file.imports:
                if not way.startswith(APP) and not other and not way.endswith("*"):
                    others.setdefault(way.rsplit(".", 1)[-1], set()).add(way)
        for file in self.files:
            here: dict[str, str] = {}
            for at, way, other in file.imports:
                place, name = way.rsplit(".", 1)
                if place in packages and name not in packages[place] | {"*", "R", "BuildConfig"}:
                    yield Fault(file.name, file.line(at), f"nothing is called {name} in {place}")
                # A small one can be a function on two things; a class is one thing.
                if name[0].isupper() and here.get(other or name, way) != way:
                    yield Fault(file.name, file.line(at), f"{other or name} is imported from two places")
                here[other or name] = way
            if any(way.endswith(".*") for _, way, _ in file.imports):
                continue
            known = set(here) | file.own | {d.name for d in file.declarations} | packages[file.package] | JAVA | FINAL | BUILT_IN | INHERITED | {"R"}
            told = set()
            for m in re.finditer(rf"(?<![\w.@$])[A-Z]\w*", file.body):
                name = m[0]
                if name in known or name in told or not (name in self.top or name in others) or self.is_entry(file, name):
                    continue
                told.add(name)
                where = sorted({f"{d.file.package}.{name}" for d in self.top.get(name, [])} or others[name])
                yield Fault(file.name, file.line(m.start()), f"{name} has no import; elsewhere it is {' or '.join(where)}")

    def extended(self):
        """`pane.isAgent` for one of ours that stands outside of every class: it needs an import like any other name."""
        ours = {name: all_ for name, all_ in self.top.items() if all(d.on for d in all_)}
        for file in self.files:
            # A class can have the same name for itself, and then nobody knows here which of the two it is. Within a function no other place reaches it.
            inside = {d.body for d in file.declarations if d.body >= 0} | {m.end() - 1 for m in re.finditer(r"\bobject\b[^{}()\n]*(?:\([^{}\n]*\))?\s*\{", file.body)}
            for d in file.declarations:
                start = file.starts[d.scope]
                if d.scope and (start in inside or file.kinds[d.scope] == "("):
                    ours.pop(d.name, None)
        for file in self.files:
            if any(way.endswith(".*") for _, way, _ in file.imports):
                continue
            here, told = {other or way.rsplit(".", 1)[-1] for _, way, other in file.imports}, set()
            for m in re.finditer(rf"\.({NAME})(\s*\()?", file.body):
                name = m[1]
                # With a great letter and no bracket it can be a word of an enum as well.
                if name in told or name[0].isupper() and not m[2] or name in here or name not in ours or self.sees(file, name):
                    continue
                told.add(name)
                yield Fault(file.name, file.line(m.start()), f".{name} has no import; it stands in {' and '.join(sorted({d.file.package for d in ours[name]}))}")

    def called(self):
        """`namesOf(addresses)` for one of ours that stands outside of every class, in another package."""
        # A thing can have a function of the same name, and in a class or a block of that thing it is called without the thing.
        on_things = {d.name for file in self.files for d in file.declarations if d.scope or d.on}
        for file in self.files:
            if any(way.endswith(".*") for _, way, _ in file.imports):
                continue
            here, told = {other or way.rsplit(".", 1)[-1] for _, way, other in file.imports}, set()
            for m in file.calls:
                name = m["name"]
                where = sorted({d.file.package for d in self.top.get(name, []) if d.kind == "fun" and not d.is_private and d.file.set in ("main", file.set)})
                if not name[0].islower() or not where or name in here | told | file.own | on_things or self.sees(file, name):
                    continue
                told.add(name)
                yield Fault(file.name, file.line(m.start()), f"{name} has no import; it stands in {' and '.join(where)}")

    def referred(self):
        """`room::idOf` for a function on a thing that is a member of a class too: Kotlin has no reference to such a one."""
        for file in self.files:
            inside = {file.around[d.body + 1]: d for d in file.declarations if d.body >= 0}
            members = {d.name for d in file.declarations if d.on and d.kind in ("fun", "val", "var") and d.scope in inside}
            for m in re.finditer(rf"::({NAME})", file.body):
                # A member of the thing itself with the same name would be meant first.
                if m[1] in members and not any(d.name == m[1] and not d.on for other in self.files for d in other.declarations):
                    yield Fault(file.name, file.line(m.start()), f"::{m[1]} stands on a thing and inside a class, and Kotlin takes no reference to it: write a block")

    # ---- what is there while a thing is made

    @staticmethod
    def done_now(file: Kotlin, begin: int, end: int) -> str:
        """What stands between two places without the blocks that somebody may call later: nobody can say here when."""
        out, k = list(file.body[begin:end]), begin + 1
        while k < end:
            if file.body[k] == "{":
                before = file.body[begin:k].rstrip()
                if before.endswith(")"):
                    before = file.body[:file.starts[file.around[begin + len(before) - 2]] if before[-2] not in OPEN else begin + len(before) - 2].rstrip()
                if not (word := re.search(r"(\w+|->)$", before)) or word[1] not in AT_ONCE | NOW:
                    stop = closing(file.body, k)
                    out[k - begin:stop - begin] = " " * (stop - k)
                    k = stop
            k += 1
        return "".join(out)

    def too_early(self):
        """`init { remember() }` above a value that remember() uses: it compiles, and the value is not there yet."""
        for file in self.files:
            inits = [m.end() for m in re.finditer(r"\binit\s*(?=\{)", file.body)]
            for home in file.declarations if inits else ():
                if home.kind not in ("class", "object") or home.body < 0:
                    continue
                inside = file.around[home.body + 1]
                begins = [at for at in inits if file.around[at] == inside]
                if not begins:
                    continue
                own = [d for d in file.declarations if d.scope == inside and not d.on]
                functions: dict[str, set[str]] = {}
                for d in own:
                    if d.kind == "fun" and (its := file.body.find("(", d.at)) >= 0 and (place := self.body_of(file, its)):
                        functions.setdefault(d.name, set()).update(re.findall(rf"(?<![\w.]){NAME}|(?<=\bthis\.){NAME}", self.done_now(file, place[0], place[1])))
                # What gets its value where it stands. One with a getter alone has none.
                values = {d.name: d.at for d in own if d.kind in ("val", "var") and re.match(rf"[^\n=]*?{NAME}\s*(?::[^\n=]*?)?(?:=(?!=)|\bby\b)", file.body[file.body.index(d.name, d.at):])
                          and not re.match(r"[^\n=]*\bget\(\)", file.body[file.body.index(d.name, d.at):])}
                for at in begins:
                    seen, now = {}, {name: name for name in re.findall(rf"(?<![\w.]){NAME}(?=\s*\()", self.done_now(file, at, closing(file.body, at))) if name in functions}
                    while now:
                        seen |= now
                        now = {other: way for name, way in now.items() for other in functions[name] if other in functions and other not in seen}
                    for name, way in sorted(seen.items()):
                        for late in sorted(value for value in functions[name] if values.get(value, -1) > at):
                            yield Fault(file.name, file.line(values[late]), f"{late} stands below init in line {file.line(at)}, and {way}() there uses it" + (f" by {name}()" if name != way else "") + " before it has its value: put it above")

    # ---- what Compose may keep

    @staticmethod
    def body_of(file: Kotlin, opens: int) -> tuple[int, int, bool] | None:
        """Where the body of a function begins and ends whose parameters begin at [opens], and whether it stands in brackets."""
        end = closing(file.body, opens) + 1
        found = re.compile(r"\s*(?::[^={\n]*)?([={])").match(file.body, end)
        if not found:
            return None
        at = found.start(1)
        if found[1] == "{":
            return at, closing(file.body, at), True
        depth, k = 0, at + 1
        while k < len(file.body) and (depth or file.body[k] != "\n" or re.match(r"\s*(?:[.?]|&&|\|\|)|\n", file.body[k + 1:k + 200])):
            depth += (file.body[k] in OPEN) - (file.body[k] in CLOSE)
            k += 1
        return at, k, False

    def kept(self):
        """`::enters` for a function inside a composable that reads a parameter or a plain value of it."""
        composable = {m["name"] for file in self.files for m in COMPOSABLE.finditer(file.body)}
        for file in self.files:
            judged = MAY_BE_KEPT.get("/".join(file.name.split("/")[-2:]), {})
            for page in COMPOSABLE.finditer(file.body):
                opens = file.body.find("(", page.end())
                place = self.body_of(file, opens) if opens >= 0 else None
                if not place:
                    continue
                begin, end, _ = place
                inside = file.body[begin:end]
                plain = {p.name for p in map(parameter, pieces(file.body[opens + 1:closing(file.body, opens)], of_types=True)) if p}
                functions = {}
                for d in file.declarations:
                    if d.kind == "fun" and begin < d.at < end and (its := file.body.find("(", d.at)) >= 0 and (range_ := self.body_of(file, its)):
                        functions[d.name] = range_
                for m in re.finditer(rf"\bval\s+({NAME})[^=\n]*?(=(?!=)|\bby\b)\s*(remember\w*\s*(?:\(\s*\)|\{{))?", inside):
                    # What stands in a function belongs to that one, and what is remembered without a condition stays.
                    if m[2] == "=" and not m[3] and not any(a < begin + m.start() < b for a, b, _ in functions.values()):
                        plain.add(m[1])
                # A parameter or a value of its own can have the same name.
                its_own = {d.name: {p.name for p in d.parameters or () if p} for d in file.declarations if d.kind == "fun" and begin < d.at < end}
                reads = {name: set(re.findall(rf"(?<![\w.]){NAME}", file.body[a:b])) - its_own.get(name, set()) - set(re.findall(rf"\bva[lr]\s+({NAME})", file.body[a:b])) for name, (a, b, _) in functions.items()}
                for m in re.finditer(rf"(?<![\w.)\]>])::({NAME})", inside):
                    if m[1] not in functions:
                        continue
                    # Who gets it. One of ours that is no composable keeps nothing by itself.
                    called = re.search(rf"({NAME})$", file.body[:max(0, file.starts[file.around[begin + m.start()]])])
                    if called and (called[1] in AT_ONCE | MADE_ANEW or called[1] not in composable and any(d.kind == "fun" for d in self.top.get(called[1], ()))):
                        continue
                    seen, now = set(), {m[1]}
                    while now:
                        seen |= now
                        now = {other for name in now for other in reads[name] if other in functions} - seen
                    if held := sorted(set().union(*(reads[name] for name in seen)) & plain - judged.get(m[1], set())):
                        yield Fault(file.name, file.line(begin + m.end()), f"::{m[1]} reads {', '.join(held[:3])}, and Compose may keep the first one for ever, for two such references are equal: write {{ {m[1]}() }}")

    @staticmethod
    def is_entry(file: Kotlin, name: str) -> bool:
        """One word of an enum of this file, or the letter that stands for a type."""
        return bool(re.search(rf"enum class [^{{]*\{{[^;}}]*\b{name}\b", file.body) or re.search(rf"(?:fun|class|interface)\s+(?:\w+\s*)?<[^>]*\b{name}\b", file.body))

    # ---- a question that is asked only sometimes

    def sometimes(self):
        ours = {m["name"] for file in self.files for m in COMPOSABLE.finditer(file.body)}

        def asked_in(text: str) -> str | None:
            return next((c["name"] for c in CALL.finditer(text) if c["name"] in ours), None) or next((c["name"] for c in THEIR_COMPOSABLE.finditer(text)), None)
        for file in self.files:
            for m in TWO_CHOICES.finditer(file.body):
                opens = file.starts[file.around[m.start() - 1]] if file.body[m.start() - 1] not in OPEN else m.start() - 1
                if re.search(r"\?\.\s*\w+\s*$", file.body[max(0, opens - 60):opens]) and asked_in(file.body[opens:m.start()]) and (asked := asked_in(file.body[m.end():self.end_of(file, m.end())])):
                    yield Fault(file.name, file.line(m.start()), f"{asked} stands in a second choice behind ?: here, and Compose then makes anew what is drawn next: write one `when`")
            for m in SOMETIMES.finditer(file.body):
                inside = file.body[m.end() + 1:closing(file.body, m.end())]
                if not CHOICE.search(inside):
                    continue
                if asked := asked_in(inside):
                    yield Fault(file.name, file.line(m.start()), f"{asked} is asked only sometimes here, and Compose then makes anew what is drawn next: ask it before, in a line of its own")

    @staticmethod
    def end_of(file: Kotlin, at: int) -> int:
        """Where the expression ends that begins at [at]: at a comma or a bracket around it, or with its line when the next one does not go on."""
        depth, k = 0, at
        while k < len(file.body):
            c = file.body[k]
            if not depth and (c in CLOSE or c in ",;" or c == "\n" and not re.match(r"\s*(?:else\b|\{|\?|\.|&&|\|\|)", file.body[k:k + 200])):
                break
            depth += (c in OPEN) - (c in CLOSE)
            k += 1
        return k

    # ---- texts and pictures

    def resources(self):
        there: dict[str, set[tuple[str, str]]] = {"main": set()}
        uses = []
        for file in sorted((self.root / SOURCE).glob("*/res/*/*")):
            kind = file.parent.name.split("-")[0]
            names = there.setdefault(file.relative_to(self.root / SOURCE).parts[0], set())
            text = file.read_text(encoding="utf-8") if file.suffix == ".xml" else ""
            text = re.sub(r"<!--.*?-->", lambda m: re.sub(r"[^\n]", " ", m[0]), text, flags=re.S)
            if kind == "values":
                names.update((tag if tag != "item" else other or "item", name.replace(".", "_")) for tag, name, other in re.findall(r"<([\w-]+)\s+name=\"([\w.]+)\"(?:\s+type=\"(\w+)\")?", text))
            else:
                names.add((kind, file.name.split(".")[0]))
            names.update(("id", name) for name in re.findall(r"@\+id/(\w+)", text))
            uses += self.used_in(file, text)
        for file in sorted((self.root / SOURCE).glob("*/AndroidManifest.xml")):
            uses += self.used_in(file, re.sub(r"<!--.*?-->", lambda m: re.sub(r"[^\n]", " ", m[0]), file.read_text(encoding="utf-8"), flags=re.S))
        for file in self.files:
            if any(way == "android.R" for _, way, _ in file.imports):
                continue
            uses += [(file.name, file.line(m.start()), file.set, m[1], m[2]) for m in re.finditer(r"(?<![\w.])R\.([a-z]+)\.(\w+)", file.code)]
        for name, line, where, kind, what in uses:
            if (kind, what) not in there["main"] | there.get(where, set()):
                yield Fault(name, line, f"there is no {kind} {what}")

    def used_in(self, file: Path, text: str):
        name, where = str(file.relative_to(self.root)), file.relative_to(self.root / SOURCE).parts[0]
        for m in re.finditer(r"[\">]@([a-z]+)/([\w.]+)", text):
            yield name, text.count("\n", 0, m.start()) + 1, where, m[1], m[2].replace(".", "_")

    def faults(self) -> list[Fault]:
        return sorted({*(f for file in self.files for f in (*self.calls(file), *self.inside(file))), *self.twice(), *self.imported(), *self.extended(), *self.called(), *self.referred(), *self.kept(), *self.too_early(), *self.sometimes(), *self.resources()})


def main(words: list[str], root: Path = ROOT) -> int:
    if words:
        print(__doc__)
        return 2
    tree = Tree(root)
    found = tree.faults()
    for one in found:
        print(f"{one.file}:{one.line}: {one.words}")
    print(f"{len(found)} faults in {len(tree.files)} files")
    # A tree without a file is not a good one.
    return 1 if found or not tree.files else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
