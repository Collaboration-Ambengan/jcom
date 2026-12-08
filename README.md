# jcom

A Java toolkit for parsing ECMA-335 (CLI) metadata and consuming WinMD files,
enabling dynamic binding and interaction with COM and WinRT components at runtime.

## Packages

### `com/`
COM interop layer.

- **`COMRuntime`** — bootstraps the COM runtime environment; handles initialisation and teardown
- **`COMObject`** — base abstraction for COM objects; manages lifetime, vtable dispatch, and interface querying
- **`COMMethod`** — represents a single COM method; handles argument marshalling and native invocation
- **`Guid`** — conversions between Java `UUID` and the 16-byte Windows GUID layout
- **`JavaDelegate`** — a COM object implemented in Java (FFM upcalls): WinRT delegates such as event and async completion handlers, which Windows calls back on its own threads
- **`IInspectable`** — Java-side projection of the WinRT `IInspectable` interface; entry point for WinRT object introspection

### `ecma335/`
Low-level ECMA-335 CLI metadata reader.

- **`CliMetadataReader`** — reads and validates CLI metadata headers; locates the metadata root and stream headers
- **`HeapReader`** — provides access to the `#Strings`, `#GUID`, `#Blob`, and `#US` heap streams
- **`MetadataTables`** — decodes the `#~` (compressed metadata) stream; exposes typed rows for all standard CLI tables
- **`TableRows`** — value types representing individual rows from CLI tables (TypeDef, MethodDef, Field, Param, etc.)

### `winmd/`
WinMD file reader and interface resolver.

- **`WinMDLocator`** — locates WinMD files on the system (Windows SDK paths, registry, side-by-side)
- **`WinMDReader`** — opens a WinMD file and drives `CliMetadataReader` to extract type and method metadata
- **`WinMDInterface`** — represents a resolved WinRT interface with its methods, parameters, and GUIDs; `slotOf(name, n)` picks the n-th overload (WinRT overloads share one name)
- **`WinMDType`** — any WinRT type (interface, delegate, runtime class, enum, struct) with what type signatures need: GUID, default interface, enum underlying type, struct fields
- **`WinMDTypeRef`** — a possibly generic type reference; parses text such as `Windows.Foundation.IAsyncOperation<Windows.Devices.Bluetooth.BluetoothAdapter>`

### `winrt/`
WinRT runtime binding layer.

- **`WinRTResolver`** — resolves WinRT class names to their factory and activation interfaces via `RoGetActivationFactory` (`activationFactory(class, interface)`), IIDs (`iid("...")`) and vtable slots
- **`WinRTProxy`** — dynamic proxy that intercepts Java interface method calls and dispatches them to the WinRT ABI
- **`WinRTSignature`** — WinRT type signatures and the IIDs of generic instances (`IAsyncOperation<T>`, `TypedEventHandler<S,A>`, ...), computed as Windows does; `WinRTResolver.iid("...")` is the shortcut
- **`WinRTBuffer`** — copies bytes into and out of WinRT `IBuffer` objects (e.g. GATT characteristic values) via `IBufferByteAccess`
- **`WinRTAsync`** — waits for `IAsyncOperation<T>` / `IAsyncAction` through their Completed handler and returns the result
- **`WinRTEvent`** — subscribes to a WinRT event (`add_X`) and unsubscribes on `close()`
- **`WinRTException`** — wraps WinRT `HRESULT` error codes as typed Java exceptions with message lookup

## Example: BLE GATT client

Verified on Windows 11 with a USB Bluetooth adapter (see `test/GattTest.java` for the full flow:
discovery, reads, notifications, close).

```java
WinRTResolver r  = WinRTResolver.create();
WinRTAsync    as = new WinRTAsync( r );
String G = "Windows.Devices.Bluetooth.GenericAttributeProfile.";

// BluetoothLEDevice.FromBluetoothAddressAsync(address)
COMObject statics = r.activationFactory( "Windows.Devices.Bluetooth.BluetoothLEDevice",
                                         "Windows.Devices.Bluetooth.IBluetoothLEDeviceStatics" );
MemorySegment pp = r.arena().allocate( ValueLayout.ADDRESS );
statics.invoke( r.winmd().getInterface( "Windows.Devices.Bluetooth.IBluetoothLEDeviceStatics" )
                 .slotOf( "FromBluetoothAddressAsync" ),
    FunctionDescriptor.of( ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS ),
    0xAABBCCDDEEFFL, pp );
COMObject device = (COMObject) as.await( new COMObject( pp.get( ValueLayout.ADDRESS, 0 ), r.arena() ),
                                         "Windows.Devices.Bluetooth.BluetoothLEDevice", 15_000 );

// Services: IBluetoothLEDevice3.GetGattServicesAsync(BluetoothCacheMode.Uncached) is the 2nd overload,
// awaited as "...GattDeviceServicesResult"; characteristics likewise. Then, for a characteristic:
//   value bytes:   WinRTBuffer.toBytes( r, buffer ) / WinRTBuffer.create( r, bytes )
//   notifications: WriteClientCharacteristicConfigurationDescriptorAsync(1) +
WinRTEvent ev = WinRTEvent.subscribe( r, characteristic, G + "IGattCharacteristic", "ValueChanged",
    "Windows.Foundation.TypedEventHandler<" + G + "GattCharacteristic, " + G + "GattValueChangedEventArgs>",
    args -> { /* args[1]: IGattValueChangedEventArgs, borrowed */ } );
// ... ev.close(); then IClosable.Close() on the services and the device to disconnect
```

## Usage as a submodule

This repo is designed to be used as a git submodule. Add it into a directory
named `jcom` inside your project's source tree so that Java import paths
resolve correctly. The directory name must be `jcom` — the package root
depends on it.

```bash
# From your project root — adjust the path to match your source layout
git submodule add git@github.com:Collaboration-Ambengan/jcom.git src/jcom
git submodule update --init src/jcom
```

After checkout the layout inside `jcom/` should be:

```
src/jcom/               ← submodule root (name this directory "jcom")
├── com/
│   ├── COMMethod.java
│   ├── COMObject.java
│   ├── COMRuntime.java
│   ├── Guid.java
│   ├── IInspectable.java
│   └── JavaDelegate.java
├── ecma335/
│   ├── CliMetadataReader.java
│   ├── HeapReader.java
│   ├── MetadataTables.java
│   └── TableRows.java
├── winmd/
│   ├── WinMDInterface.java
│   ├── WinMDLocator.java
│   ├── WinMDReader.java
│   ├── WinMDType.java
│   └── WinMDTypeRef.java
└── winrt/
    ├── WinRTAsync.java
    ├── WinRTBuffer.java
    ├── WinRTEvent.java
    ├── WinRTException.java
    ├── WinRTProxy.java
    ├── WinRTResolver.java
    └── WinRTSignature.java
```

If you are using [mgit](https://github.com/blue-wind-25/mgit), the parent repo
manages this submodule automatically — `mgit pull`, `mgit commit`, and
`mgit push` all handle submodule ordering correctly.

## Additional files

- **`WinMDDump.java`** — standalone CLI utility; dumps human-readable metadata
  from a WinMD file to stdout. Run directly with `javac` and `java`, no
  build system required.
- **`test/`** — test programs (`jcom.test`): signatures on any OS; COM, async and callbacks on Windows. See `test/README.md`.
- **`CLAUDE.md`** — notes for AI coding agents working in this codebase.
- **`How-to-Obtain-WinMD.txt`** — instructions for locating WinMD files on
  Windows SDK installations.

## License

Apache License 2.0 — see `LICENSE_APACHEv2.txt`.
