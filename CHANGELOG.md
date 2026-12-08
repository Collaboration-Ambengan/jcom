# Changelog

## 0.1.0 (2026-12-09), first pre-release

- **ECMA-335 / WinMD:** metadata reader (heaps, tables, signatures); several WinMD
  files (or a directory) in one reader; locates the system's own
  `%SystemRoot%\System32\WinMetadata` (no Windows SDK needed).
- **COM:** `COMObject` (QueryInterface, vtable calls, reference counting),
  `COMMethod`, `IInspectable`, `Guid`, `JavaDelegate` (Java callbacks as COM objects).
- **WinRT:** `WinRTResolver` (activation, activation factories, method slots incl.
  overloads, IIDs of parameterized interfaces), `WinRTAsync` (await async operations and
  actions with a timeout), `WinRTEvent` (subscribe / unsubscribe events),
  `WinRTBuffer` (IBuffer to and from byte arrays), `WinRTSignature`.
- **Memory:** call temporaries live in short-lived arenas, so long-running programs do
  not grow.
- **Tests:** `jcom.test` (signatures, IIDs, COM basics, callbacks, Bluetooth LE GATT).
- **Build:** `build.sh` / `build.cmd` make the library, sources and test jars.

API changes made just before this release (for code written against the source
before 0.1.0):
- `COMRuntime.activateInstance`, `getActivationFactory`, `createHString` and
  `hstringToString` no longer take an `Arena`.
- `COMMethod.invokeAsync` is removed; use `WinRTAsync`.
