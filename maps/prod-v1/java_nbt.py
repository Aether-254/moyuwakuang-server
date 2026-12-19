"""Use Java modified UTF-8 for NBT strings, including supplementary emoji."""

import nbtlib.tag as tag
import nbtlib.nbt as file_format


def write_string(value, fileobj, byteorder="big"):
    utf16 = value.encode("utf-16-be", "surrogatepass")
    data = bytearray()
    for offset in range(0, len(utf16), 2):
        unit = int.from_bytes(utf16[offset:offset + 2], "big")
        if 0 < unit < 128:
            data.append(unit)
        elif unit < 2048:
            data.extend((0xC0 | unit >> 6, 0x80 | unit & 63))
        else:
            data.extend((0xE0 | unit >> 12, 0x80 | (unit >> 6) & 63, 0x80 | unit & 63))
    tag.write_numeric(tag.USHORT, len(data), fileobj, byteorder)
    fileobj.write(data)


def read_string(fileobj, byteorder="big"):
    length = tag.read_numeric(tag.USHORT, fileobj, byteorder)
    encoded = fileobj.read(length).replace(b"\xc0\x80", b"\0")
    text = encoded.decode("utf-8", "surrogatepass")
    return text.encode("utf-16-be", "surrogatepass").decode("utf-16-be", "surrogatepass")


def install():
    tag.write_string = file_format.write_string = write_string
    tag.read_string = file_format.read_string = read_string
