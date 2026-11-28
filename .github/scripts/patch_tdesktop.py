import pathlib
import re
import sys

root = pathlib.Path(sys.argv[1])
pem_path = pathlib.Path(sys.argv[2])
ip = sys.argv[3] if len(sys.argv) > 3 else "89.169.12.230"
port = int(sys.argv[4]) if len(sys.argv) > 4 else 2398

pem = pem_path.read_text(encoding="utf-8").strip()
lines = pem.splitlines()
body = "\\\n".join(
    line.replace("\\", "\\\\").replace('"', '\\"') + "\\n"
    for line in lines[:-1]
) + "\\\n" + lines[-1].replace("\\", "\\\\").replace('"', '\\"')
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
text, n = re.subn(
    r'const BuiltInDc kBuiltInDcsIPv6\[\] = \{.*?\n\};',
    'const BuiltInDc kBuiltInDcsIPv6[] = {\n};',
    text,
    count=1,
    flags=re.DOTALL,
)
assert n == 1, "kBuiltInDcsIPv6 block not found"
text, n = re.subn(
    r'const char \*kPublicRSAKeys\[\] = \{.*?\n\};',
    rsa_block,
    text,
    count=1,
    flags=re.DOTALL,
)
assert n == 1, "kPublicRSAKeys block not found"
dc_options.write_text(text, encoding="utf-8")

version = root / "Telegram/SourceFiles/core/version.h"
text = version.read_text(encoding="utf-8")
text = text.replace('constexpr auto AppNameOld = "Telegram Win (Unofficial)"_cs;',
                    'constexpr auto AppNameOld = "Flashgram Win (Unofficial)"_cs;')
text = text.replace('constexpr auto AppName = "Telegram Desktop"_cs;',
                    'constexpr auto AppName = "Flashgram"_cs;')
text = text.replace('constexpr auto AppFile = "Telegram"_cs;',
                    'constexpr auto AppFile = "Flashgram"_cs;')
version.write_text(text, encoding="utf-8")

rc = root / "Telegram/Resources/winrc/Telegram.rc"
text = rc.read_text(encoding="utf-8")
text = text.replace('"CompanyName", "Telegram FZ-LLC"', '"CompanyName", "Flashgram"')
text = text.replace('"FileDescription", "Telegram Desktop"', '"FileDescription", "Flashgram"')
text = text.replace('"ProductName", "Telegram Desktop"', '"ProductName", "Flashgram"')
rc.write_text(text, encoding="utf-8")

print("patched tdesktop: DC=2 %s:%d, RSA fingerprint key installed, branding=Flashgram" % (ip, port))
