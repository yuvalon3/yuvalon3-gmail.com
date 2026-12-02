#!/usr/bin/env sh
# Mac / Linux: double-click or run ./start.sh
cd "$(dirname "$0")"
python3 -m pip install -q -U -r requirements.txt
python3 server.py --lan
