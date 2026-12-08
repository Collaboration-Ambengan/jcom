# jcom tests

Plain `main` programs (no test framework). Each prints `PASS`/`FAIL` lines and a
`RESULT` line, and exits with status 1 if anything failed.

| Class | Needs | Checks |
|---|---|---|
| `SignatureTest` | any OS | type signatures and parameterized IIDs against published values; overload slots |
| `BasicTest` | Windows | RoInitialize, HSTRING, activation, IInspectable, QueryInterface, COMMethod, WinRTProxy, factories, IBuffer round trip, error HRESULTs |
| `IidTest` | Windows | async objects accept the computed `IAsyncOperation<T>` IIDs |
| `GattTest` | Windows + Bluetooth adapter + a connectable peripheral | `GattTest <address> [winmd]`: find by address, uncached service/characteristic discovery, reads, notifications on/off, close |
| `CallbackTest` | Windows | JavaDelegate, WinRTAsync, WinRTEvent, thread-pool callbacks, lifetime; add `--radio` for the tests that need a Bluetooth radio and an advertiser nearby |

All take the path of a full `Windows.winmd` as an optional argument (`GattTest`: after the address; default: found by
`WinMDLocator`). See `../How-to-Obtain-WinMD.txt`; never commit that file.

```
javac -d classes $(find jcom -name '*.java')       # from the directory containing jcom/
java --enable-native-access=ALL-UNNAMED -cp classes jcom.test.BasicTest "C:\...\Windows.winmd"
```

Known issue (Windows 11, USB adapter in a VM): now and then service discovery (the connect)
does not complete and `GattTest` ends with a `TimeoutException` after 30 s; seen twice right
after a scanning test, then 10 runs in a row passed. Cause not known yet.
