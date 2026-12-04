import pathlib
import re
import sys

root = pathlib.Path(sys.argv[1])
pem_path = pathlib.Path(sys.argv[2])
ip = sys.argv[3] if len(sys.argv) > 3 else "89.169.12.230"
port = int(sys.argv[4]) if len(sys.argv) > 4 else 2398

pem = pem_path.read_text(encoding="utf-8").strip()
lines = pem.splitlines()
body = "\\n\\\n".join(
    line.replace("\\", "\\\\").replace('"', '\\"')
    for line in lines
)
rsa_block = 'const char *kPublicRSAKeys[] = { "\\\n' + body + '" };'

dc_options = root / "Telegram/SourceFiles/mtproto/mtproto_dc_options.cpp"
text = dc_options.read_text(encoding="utf-8")
text, n = re.subn(
    r'const BuiltInDc kBuiltInDcs\[\] = \{.*?\n\};',
    'const BuiltInDc kBuiltInDcs[] = {\n'
    '\t{ 2, "' + ip + '", ' + str(port) + ' },\n'
    '};',
    text,
    count=1,
    flags=re.DOTALL,
)
assert n == 1, "kBuiltInDcs block not found"
# MSVC rejects a zero-sized array, so keep one sentinel entry and skip it below.
text, n = re.subn(
    r'const BuiltInDc kBuiltInDcsIPv6\[\] = \{.*?\n\};',
    'const BuiltInDc kBuiltInDcsIPv6[] = {\n'
    '\t{ 0, "0.0.0.0", 0 },\n'
    '};',
    text,
    count=1,
    flags=re.DOTALL,
)
assert n == 1, "kBuiltInDcsIPv6 block not found"
text, n = re.subn(
    r'(\tfor \(const auto &entry : listv6\) \{\n)',
    r'\1\t\tif (!entry.id || !entry.ip) {\n\t\t\tcontinue;\n\t\t}\n',
    text,
    count=1,
)
assert n == 1, "IPv6 loop not found"
# Patch the test-mode DC arrays too. Otherwise tdesktop can still fall back
# to the official Telegram test IPs (149.154.175.10 etc.) and, with regional
# blocking of those addresses, appears to require a proxy/VPN.
text, n = re.subn(
    r'const BuiltInDc kBuiltInDcsTest\[\] = \{.*?\n\};',
    'const BuiltInDc kBuiltInDcsTest[] = {\n'
    '\t{ 2, "' + ip + '", ' + str(port) + ' },\n'
    '};',
    text, count=1, flags=re.DOTALL,
)
assert n == 1, "test DC block not found"
text, n = re.subn(
    r'const BuiltInDc kBuiltInDcsIPv6Test\[\] = \{.*?\n\};',
    'const BuiltInDc kBuiltInDcsIPv6Test[] = {\n'
    '\t{ 0, "0.0.0.0", 0 },\n'
    '};',
    text, count=1, flags=re.DOTALL,
)
assert n == 1, "test IPv6 DC block not found"
# A callable replacement keeps backslash+n sequences literal. A plain string
# replacement would be processed by re.sub and turn them into real newlines,
# breaking the C++ string literal.
# The public-key block ends with a quote immediately before `};` (see below).
# A generic `.*?\n};` would swallow everything up to a *later* `};` at the end
# of the file -- deleting `} // namespace` and leaving every DcOptions method
# defined inside the anonymous namespace (MSVC C2888/C1075). Match the closing
# quote explicitly and assert the anonymous namespace remains intact.
text, n = re.subn(
    r'const char \*kPublicRSAKeys\[\] = \{.*?" \};',
    lambda _: rsa_block,
    text,
    count=1,
    flags=re.DOTALL,
)
assert n == 1, "kPublicRSAKeys block not found"
assert "} // namespace" in text, "anonymous namespace closing was lost"
# Balance check on the edited translation unit: an unmatched '{' means the
# patch corrupted the file and the build would die with C1075 later.
assert text.count("{") == text.count("}"), "brace balance broken in dc_options.cpp"
dc_options.write_bytes(text.encode("utf-8"))

version = root / "Telegram/SourceFiles/core/version.h"
text = version.read_text(encoding="utf-8")
text = text.replace('constexpr auto AppNameOld = "Telegram Win (Unofficial)"_cs;',
                    'constexpr auto AppNameOld = "Flashgram Win (Unofficial)"_cs;')
text = text.replace('constexpr auto AppName = "Telegram Desktop"_cs;',
                    'constexpr auto AppName = "Flashgram"_cs;')
text = text.replace('constexpr auto AppFile = "Telegram"_cs;',
                    'constexpr auto AppFile = "Flashgram"_cs;')
version.write_bytes(text.encode("utf-8"))

rc = root / "Telegram/Resources/winrc/Telegram.rc"
text = rc.read_text(encoding="utf-8")
text = text.replace('"CompanyName", "Telegram FZ-LLC"', '"CompanyName", "Flashgram"')
text = text.replace('"FileDescription", "Telegram Desktop"', '"FileDescription", "Flashgram"')
text = text.replace('"ProductName", "Telegram Desktop"', '"ProductName", "Flashgram"')
rc.write_bytes(text.encode("utf-8"))

print("patched tdesktop: DC=2 %s:%d, RSA fingerprint key installed, branding=Flashgram" % (ip, port))
