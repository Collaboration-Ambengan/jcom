# jcom tests

Plain `main` programs (no test framework). Each prints `PASS`/`FAIL` lines and a
`RESULT` line, and exits with status 1 if anything failed.

| Class | Needs | Checks |
|---|---|---|
| `SignatureTest` | any OS | type signatures and parameterized IIDs against published values |
| `BasicTest` | Windows | RoInitialize, HSTRING, activation, IInspectable, QueryInterface, COMMethod, WinRTProxy, factories, error HRESULTs |
| `IidTest` | Windows | async objects accept the computed `IAsyncOperation<T>` IIDs |
| `CallbackTest` | Windows | JavaDelegate, WinRTAsync, WinRTEvent, thread-pool callbacks, lifetime; add `--radio` for the tests that need a Bluetooth radio and an advertiser nearby |

All take the path of a full `Windows.winmd` as the first argument (default: found by
`WinMDLocator`). See `../How-to-Obtain-WinMD.txt`; never commit that file.

```
javac -d classes $(find jcom -name '*.java')       # from the directory containing jcom/
java --enable-native-access=ALL-UNNAMED -cp classes jcom.test.BasicTest "C:\...\Windows.winmd"
```
