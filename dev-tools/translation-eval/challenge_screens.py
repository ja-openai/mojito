#!/usr/bin/env python3
"""Render four invented screens; no application screenshots or external assets."""

import argparse
from pathlib import Path
import subprocess
import tempfile


STYLE = """
*{box-sizing:border-box}body{margin:0;background:#eef2f7;color:#18283d;
font:22px Arial,sans-serif;width:1100px;height:740px;padding:65px 95px}
main{position:relative;background:white;border:1px solid #d3dce7;border-radius:18px;
width:910px;height:610px;padding:48px;box-shadow:0 14px 45px #23395114}
h1{font-size:36px;margin:0;font-weight:600}h2{font-size:30px;font-weight:600;margin:0}
header{display:flex;align-items:center;gap:22px}.badge{padding:9px 19px;background:#d9f3e4;
border-radius:30px;color:#216447;font-size:20px}.dot{display:inline-block;width:9px;
height:9px;background:#26754d;border-radius:50%;margin-right:9px}
.bottom{position:absolute;bottom:48px;left:48px;right:48px;display:flex;gap:16px;
justify-content:flex-end;align-items:center}button{font:600 22px Arial,sans-serif;
border:1px solid #aab8cb;background:white;color:#23364f;padding:17px 34px;border-radius:9px}
.primary{background:#235ad9;border-color:#235ad9;color:white}.danger{background:#bb3444;
border-color:#bb3444;color:white}.link{color:#235ad9;font-size:20px;text-decoration:underline}
.lines{margin-top:60px;width:480px}.line{height:13px;background:#e5eaf1;border-radius:5px;
margin-bottom:22px}.line:nth-child(2){width:75%}.line:nth-child(3){width:90%}
.folder{width:210px;height:138px;background:#d5e2fb;border:3px solid #86a5df;
border-radius:12px;position:absolute;top:230px;left:350px}
.folder:before{content:'';position:absolute;top:-29px;left:-3px;width:90px;height:29px;
background:#d5e2fb;border:3px solid #86a5df;border-bottom:0;border-radius:10px 10px 0 0}
.calendar{margin-top:30px;width:440px;border:2px solid #adbed4;border-radius:12px;padding:25px;
display:grid;grid-template-columns:repeat(7,1fr);gap:12px;border-top:24px solid #4d79c7}
.day{height:27px;background:#e8edf5;border-radius:4px}.away{background:#b9d9cf}
.category{margin-top:45px}.roster{position:absolute;top:180px;left:60px;right:60px;
display:flex;gap:35px;opacity:.35}.person{position:relative;width:110px;height:130px}
.person:before{content:'';position:absolute;top:0;left:30px;width:50px;height:50px;
border-radius:50%;background:#8297b2}.person:after{content:'';position:absolute;top:61px;
width:110px;height:68px;border-radius:48px 48px 12px 12px;background:#8297b2}
.modal{position:absolute;top:175px;left:210px;width:490px;height:330px;background:white;
border:1px solid #b9c4d3;border-radius:14px;box-shadow:0 16px 60px #1e304b30;padding:35px}
.exit{position:relative;width:65px;height:95px;border:6px solid #798ca6;border-right:0;
border-radius:5px;margin:0 auto 30px}.arrow{position:absolute;width:80px;height:7px;
background:#bb3444;top:37px;left:30px}.arrow:after{content:'';position:absolute;right:0;top:-10px;
width:25px;height:25px;border-top:7px solid #bb3444;border-right:7px solid #bb3444;transform:rotate(45deg)}
.modal .bottom{left:35px;right:35px;bottom:35px;justify-content:center}
.details{position:absolute;bottom:112px;left:48px}.modal .details{left:35px;bottom:115px}
"""


def screens():
    lines = '<div class="lines">' + '<div class="line"></div>' * 3 + '</div>'
    calendar = '<div class="calendar">' + ''.join(
        '<i class="day away"></i>' if 9 <= i <= 13 else '<i class="day"></i>'
        for i in range(28)) + '</div>'
    return {
        "visual_open_status": '<header><h1>Case 47</h1><span class="badge"><i class="dot"></i>Open</span></header>'
                              + lines + '<div class="bottom"><button>Close</button></div>',
        "visual_open_action": '<header><h1>Case 47</h1></header><div class="folder"></div>'
                              '<div class="bottom"><button class="primary">Open</button><button>Close</button></div>',
        "visual_leave_category": '<header><h1>Team</h1></header><div class="category"><h2>Leave</h2>'
                                 + calendar + '</div><span class="details link">Details</span>'
                                 '<div class="bottom"><button>Cancel</button></div>',
        "visual_leave_action": '<header><h1>Team</h1></header><div class="roster">'
                               + '<div class="person"></div>' * 4
                               + '</div><div class="modal"><div class="exit"><i class="arrow"></i></div>'
                               '<span class="details link">Details</span><div class="bottom">'
                               '<button class="danger">Leave</button><button>Cancel</button></div></div>',
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--browser", required=True, help="Chromium-compatible browser executable")
    parser.add_argument("--out", type=Path, default=Path(__file__).parent / "challenge-screens")
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    for name, body in screens().items():
        html = args.out / (name + ".html")
        html.write_text('<!doctype html><meta charset="utf-8"><title>Synthetic interface</title>'
                        '<style>' + STYLE + '</style><main>' + body + '</main>\n')
        with tempfile.TemporaryDirectory(prefix="translation-fixture-browser-") as profile:
            subprocess.run([args.browser, "--headless", "--disable-gpu", "--no-first-run",
                            "--disable-background-networking", "--hide-scrollbars",
                            "--window-size=1100,740", "--force-device-scale-factor=1",
                            "--user-data-dir=" + profile,
                            "--screenshot=" + str((args.out / (name + ".png")).resolve()),
                            html.resolve().as_uri()], check=True, capture_output=True, timeout=45)
        print(name)


if __name__ == "__main__":
    main()
