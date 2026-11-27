# SpamThatJob

Die verbindliche Architektur steht in [ARCHITECTURE.md](ARCHITECTURE.md). Der Bau folgt [BUILD.md](BUILD.md).

`legacy/` ist der verworfene Python-Prototyp. Neuer Code importiert nichts daraus und übernimmt keine Cookies, Sessions oder Header aus `legacy/config.py`.
