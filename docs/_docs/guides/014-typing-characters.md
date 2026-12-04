---
layout: doc
title: "Characters and input languages"
date: 2026-09-04 10:00:00 -0800
categories: guides
permalink: /docs/guides/typing-characters/
---

Use Mojito's **Characters** menu for common spaces, punctuation, and direction
marks. For more characters, use your computer's character picker. To type in
another language, select a keyboard layout or input method in your system settings.
An input method editor (IME) helps compose text in languages such as Japanese or
Chinese; a character picker lets you choose individual symbols or emoji.

Click in the translation and place the caret before using a system shortcut.
These shortcuts operate your computer's tools directly; Mojito's menu provides
instructions for opening them.

To enter « or », choose **Characters > Left guillemet** or **Characters > Right
guillemet**. Each inserts one quotation mark at the caret or replaces the
selected text. Use **Characters > No-break space** to keep adjacent words together.

## Insert a word joiner

Place the caret between the characters you want to keep together, then choose
**Characters > Word joiner**. This inserts **U+2060 WORD JOINER**, which prevents
a line break at that position without adding a visible space. It is useful for
CJK text where a non-breaking space would introduce an unwanted gap.

With hidden characters visible, the editor shows a **WJ** marker so you can find
the inserted character. The marker is only an editing aid; the translation stores
the invisible word joiner.

## macOS

### Open the character picker

Press **Control + Command + Space** to open Character Viewer.
**Fn/Globe + E** is another supported shortcut. [Apple: Mac keyboard shortcuts](https://support.apple.com/en-us/102650)

You can also choose **Edit > Emoji & Symbols** from the application's menu bar.
Search or browse, then click a character to insert it; in the expanded viewer,
double-click the character. [Apple: Use emoji and symbols](https://support.apple.com/guide/mac-help/mchlp1560/mac)

### Switch or add an input language

Press **Control + Space** to return to the last input source you used, or
**Control + Option + Space** for the next source. You can also choose a source
from the **Input menu** in the menu bar.

To add one, open **System Settings > Keyboard**, find **Text Input**, and select
**Edit > +**. Choose the language and input source, then select **Add**.
The Input menu's **Show Keyboard Viewer** displays the selected layout.
[Apple: Write in another language](https://support.apple.com/guide/mac-help/mchlp1406/mac)

## Windows 11

### Open the emoji and symbol picker

Press **Windows + . (period)** while editing text. Choose **Symbols** for
punctuation and other symbols, or choose an emoji. For additional characters,
search for **Character Map** from Start, copy a character, and paste it into your
translation. [Microsoft: Keyboard and text tools](https://support.microsoft.com/en-us/accessibility/windows/use-a-screen-reader-to-explore-and-navigate-different-keyboard-and-text-tools-in-windows)

### Switch or add an input language

Hold **Windows** and press **Space** to cycle through installed keyboards, or
select the input language icon in the taskbar.

To add a language, open **Settings > Time & language > Language & region** and
select **Add a language**. To add a keyboard for an installed language, open its
**… > Language options**, then select **Add a keyboard** under **Keyboards**.
[Microsoft: Language and keyboard settings](https://support.microsoft.com/en-us/windows/hardware/input-devices/manage-the-language-and-keyboard-input-layout-settings-in-windows)

For an IME language such as Japanese, select the installed language first. Then
right-click its **IME options** icon in the taskbar to choose an input mode or
open IME settings. Available modes depend on the language.
[Microsoft: Input methods for East Asian languages](https://support.microsoft.com/en-us/windows/hardware/input-devices/advanced-input-methods-for-east-asian-languages)

System instructions and default shortcuts verified against the linked support
pages on September 4, 2026. Use the system menus if your shortcuts are customized.
