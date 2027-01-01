# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
"""One request to lite's server from Python, as the person signed in: what a script of theirs would be.

Prints the answer's status, then its body. The server must prove itself too (requests-gssapi's own rule)."""

import sys

import requests
from requests_gssapi import HTTPSPNEGOAuth


def main() -> None:
    url, request, handed_on = sys.argv[1:]
    with open(request, "rb") as body:
        answer = requests.post(
            url,
            data=body.read(),
            auth=HTTPSPNEGOAuth(delegate=handed_on == "handed-on"),
            timeout=60,
        )
    print(answer.status_code)
    print(answer.text)


if __name__ == "__main__":
    main()
