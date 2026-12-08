/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.test;

import jcom.winmd.*; import jcom.winrt.*; import java.nio.file.Path; import java.util.*;
/**
 * Type signatures and IIDs against published values; runs on any OS (only reads the .winmd).
 *
 * Usage: java --enable-native-access=ALL-UNNAMED -cp &lt;classes&gt; jcom.test.SignatureTest [path/to/Windows.winmd]
 */
public class SignatureTest {
  public static void main(String[] a) throws Exception {
    WinMDReader r = new WinMDReader(); r.loadAll(a.length > 0 ? WinMDLocator.expand(Path.of(a[0])) : WinMDLocator.findAll());
    WinRTSignature s = new WinRTSignature(r);
    String[][] known = {
      {"Windows.Foundation.IAsyncOperation<Boolean>", "cdb5efb3-5788-509d-9be1-71ccb8a3362a"},
      {"Windows.Foundation.IAsyncOperation<UInt32>", "ef60385f-be78-584b-aaef-7829ada2b0de"},
      {"Windows.Foundation.Collections.IVector<String>", "98b9acc1-4b56-532e-ac73-03d5291cca90"},
      {"Windows.Foundation.Collections.IIterable<String>", "e2fcc7c1-3bfc-5a0b-b2b0-72e769d1cb7e"},
      {"Windows.Foundation.IReference<Int32>", "548cefbd-bc8a-5fa0-8df2-957440fc8bf4"},
      {"Windows.Foundation.TypedEventHandler<Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementWatcher, Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementReceivedEventArgs>", "90eb4eca-d465-5ea0-a61c-033c8c5ecef2"},
    };
    int f=0;
    for (String[] k : known) { UUID u = s.iid(WinMDTypeRef.parse(k[0])); boolean ok=u.toString().equals(k[1]); if(!ok)f++;
      System.out.println((ok?"PASS ":"FAIL ")+k[0]+" = "+u+(ok?"":" expected "+k[1])); }
    for (String n : new String[]{"Windows.Devices.Bluetooth.BluetoothAdapter","Windows.Devices.Enumeration.DeviceInformationCollection",
        "Windows.Devices.Bluetooth.GenericAttributeProfile.GattCommunicationStatus","Windows.Devices.Bluetooth.BluetoothLEAppearance",
        "Windows.Devices.Bluetooth.GenericAttributeProfile.GattCharacteristicProperties","Windows.Foundation.Point","Windows.Foundation.TypedEventHandler`2"})
      System.out.println(r.getType(n) + "\n   sig: " + (r.getType(n).genericArity()==0 ? s.signature(new WinMDTypeRef(n)) : "-"));
    WinMDInterface d3 = r.getInterface("Windows.Devices.Bluetooth.IBluetoothLEDevice3");
    int s0 = d3.slotOf("GetGattServicesAsync", 0), s1 = d3.slotOf("GetGattServicesAsync", 1);
    boolean okOv = s0 == d3.slotOf("GetGattServicesAsync") && s1 > s0;
    if (!okOv) f++;
    System.out.println((okOv?"PASS ":"FAIL ")+"overload slots GetGattServicesAsync #0="+s0+" #1="+s1);
    System.out.println("RESULT fails="+f);
    if (f > 0) System.exit(1);
  }
}
