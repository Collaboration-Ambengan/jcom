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

All take an optional metadata path: a `.winmd` file or a directory of them (`GattTest`: after the address).
Default: `WinMDLocator.findAll()`, i.e. on Windows the system's own `System32\WinMetadata`. On Linux,
`SignatureTest` needs a copy (see `../How-to-Obtain-WinMD.txt`); never commit those files.

```
javac -d classes $(find jcom -name '*.java')       # from the directory containing jcom/
java --enable-native-access=ALL-UNNAMED -cp classes jcom.test.BasicTest
```

Known issue (Windows 11, USB adapter in a VM): now and then service discovery (the connect)
does not complete and `GattTest` ends with a `TimeoutException` after 30 s; seen twice right
after a scanning test, then 10 runs in a row passed. Cause not known yet.
