"""Read the four length-1944 WLAN QC-LDPC prototypes from a local IEEE 802.11-2024 PDF."""
import argparse
import re

import pymupdf


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pdf")
    args = parser.parse_args()
    with pymupdf.open(args.pdf) as doc:
        page = " ".join(doc[5680].get_text().split())
    if "Table F-3" not in page or "1944 bits" not in page:
        raise ValueError("Expected IEEE 802.11-2024 Table F-3 on PDF page 5681")
    sections = re.split(r"\([abcd]\) Coding rate R = (\d/\d)\.", page.split("Authorized licensed")[0])
    if sections[1::2] != ["1/2", "2/3", "3/4", "5/6"]:
        raise ValueError("Unexpected Table F-3 rate order")
    rows = []
    for block, height, edges in zip(sections[2::2], (12, 8, 6, 4), (86, 88, 85, 79)):
        cells = [-1 if token == "-" else int(token) for token in block.split()]
        if (len(cells) != height * 24 or sum(s >= 0 for s in cells) != edges
                or any(s < -1 or s >= 81 for s in cells)):
            raise ValueError("Bad LDPC matrix dimensions, shift or edge count")
        rows.extend(cells[i:i+24] for i in range(0, len(cells), 24))
    for row in rows:
        print(*row)


if __name__ == "__main__":
    main()
