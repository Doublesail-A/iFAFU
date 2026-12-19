# Calendar data

The application reads small JSON records using the original iFAFU Holiday model. School documents are processed only by the repository workflow; PDFBox and JExcelAPI are no longer included in the APK.

- Public school documents: [sources](../tools/calendars/fixtures/SOURCES.md).
- Statutory holiday facts, used only for festivals the school explicitly defers to the State Council: [NateScarlet/holiday-cn](https://github.com/NateScarlet/holiday-cn), MIT. Its notice URLs remain in the generator source. License retained in app assets/licenses.
- Build-time document readers: pdfplumber (MIT), openpyxl (MIT), python-docx (MIT), xlrd (BSD-3-Clause), Beautiful Soup (MIT). Installed from their published distributions by tools/calendars/requirements.txt; not bundled into the application.

# Material 3 themes

The fixed palette picker takes visual inspiration and seed colors from [Legado with MD3](https://github.com/HapeLee/legado-with-MD3/tree/main/app/src/main/java/io/legado/app/ui/theme/colorScheme). iFAFU's light and dark resource values were generated with Google's [Material Color Utilities](https://github.com/material-foundation/material-color-utilities) from Material Components for Android 1.11.0. The picker uses native Android views.
