/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.test;

import jcom.com.*; import jcom.winrt.*; import jcom.winmd.*;
import java.lang.foreign.*; import java.nio.charset.StandardCharsets; import java.util.*; import java.util.concurrent.*;
/**
 * GATT client on Windows against a real BLE peripheral: find it by address, discover services and
 * characteristics (uncached), read every readable characteristic, enable notifications on the first
 * notifiable one for a few seconds (printing what arrives), disable them, close.
 *
 * Usage: java --enable-native-access=ALL-UNNAMED -cp &lt;classes&gt; jcom.test.GattTest &lt;address&gt; [path/to/Windows.winmd]
 *   address: 12 hex digits, e.g. AABBCCDDEEFF (the peripheral must be advertising and connectable)
 */
public class GattTest {
  static WinRTResolver r; static Arena ar; static WinRTAsync as;
  static final String G = "Windows.Devices.Bluetooth.GenericAttributeProfile.";
  static final FunctionDescriptor HR_A = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
  static final FunctionDescriptor HR_I_A = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS);
  static long T0 = System.currentTimeMillis();
  static void log(String s){ System.out.printf("[%5d ms] %s%n", System.currentTimeMillis()-T0, s); }
  static WinMDInterface I(String n){ return r.winmd().getInterface(n); }
  static COMObject qi(COMObject o, String n){ COMObject q = r.queryInterface(o, n); if (q==null) throw new IllegalStateException("no "+n); return q; }
  static MemorySegment out(COMObject o, String iface, String m, MemoryLayout l) throws Throwable {
    MemorySegment p = ar.allocate(l); COMObject q = qi(o, iface);
    try { COMRuntime.checkHResult((int) q.invoke(I(iface).slotOf(m), HR_A, p)); } finally { q.release(); } return p; }
  static COMObject obj(COMObject o, String iface, String m) throws Throwable { return new COMObject(out(o,iface,m,ValueLayout.ADDRESS).get(ValueLayout.ADDRESS,0), ar); }
  static int i32(COMObject o, String iface, String m) throws Throwable { return out(o,iface,m,ValueLayout.JAVA_INT).get(ValueLayout.JAVA_INT,0); }
  static UUID uuid(COMObject o, String iface) throws Throwable { return Guid.fromSegment(out(o,iface,"get_Uuid",MemoryLayout.sequenceLayout(16, ValueLayout.JAVA_BYTE))); }
  static List<COMObject> list(COMObject vv, String elem) throws Throwable {
    String VV = "Windows.Foundation.Collections.IVectorView<"+elem+">";
    COMObject v = vv.queryInterface(r.iid(VV)); var VI = I("Windows.Foundation.Collections.IVectorView`1");
    MemorySegment pn = ar.allocate(ValueLayout.JAVA_INT); v.invoke(VI.slotOf("get_Size"), HR_A, pn);
    List<COMObject> res = new ArrayList<>();
    for (int i=0;i<pn.get(ValueLayout.JAVA_INT,0);i++){ MemorySegment pp=ar.allocate(ValueLayout.ADDRESS);
      COMRuntime.checkHResult((int) v.invoke(VI.slotOf("GetAt"), HR_I_A, i, pp)); res.add(new COMObject(pp.get(ValueLayout.ADDRESS,0), ar)); }
    v.release(); return res; }
  static void close(COMObject o){ try { COMObject c = qi(o, "Windows.Foundation.IClosable"); c.invoke(I("Windows.Foundation.IClosable").slotOf("Close"), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)); c.release(); } catch (Throwable t) { log("close: "+t); } }
  static String props(int p){ StringJoiner j=new StringJoiner("|"); String[] n={"Broadcast","Read","WriteNoRsp","Write","Notify","Indicate"}; for(int i=0;i<6;i++) if((p&(1<<i))!=0) j.add(n[i]); return j.toString(); }

  public static void main(String[] a) throws Throwable {
    if (a.length < 1) { System.err.println("usage: GattTest <address-hex> [Windows.winmd]"); System.exit(2); }
    long addr = Long.parseUnsignedLong(a[0].replace(":", ""), 16);
    r = a.length > 1 ? WinRTResolver.create(java.nio.file.Path.of(a[1])) : WinRTResolver.create(); ar = r.arena(); as = new WinRTAsync(r);
    COMObject st = r.activationFactory("Windows.Devices.Bluetooth.BluetoothLEDevice", "Windows.Devices.Bluetooth.IBluetoothLEDeviceStatics");
    MemorySegment pp = ar.allocate(ValueLayout.ADDRESS);
    COMRuntime.checkHResult((int) st.invoke(I("Windows.Devices.Bluetooth.IBluetoothLEDeviceStatics").slotOf("FromBluetoothAddressAsync"),
      FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS), addr, pp));
    COMObject dev = (COMObject) as.await(new COMObject(pp.get(ValueLayout.ADDRESS,0), ar), "Windows.Devices.Bluetooth.BluetoothLEDevice", 15000);
    if (dev == null) { log("device not found"); System.out.println("RESULT FAIL device not found"); System.exit(1); }
    MemorySegment hs = out(dev, "Windows.Devices.Bluetooth.IBluetoothLEDevice", "get_Name", ValueLayout.ADDRESS).get(ValueLayout.ADDRESS,0);
    log("device: " + COMRuntime.hstringToString(hs, ar) + ", connection status " + i32(dev, "Windows.Devices.Bluetooth.IBluetoothLEDevice", "get_ConnectionStatus"));
    COMRuntime.deleteHString(hs);
    // services, uncached
    COMObject d3 = qi(dev, "Windows.Devices.Bluetooth.IBluetoothLEDevice3");
    COMRuntime.checkHResult((int) d3.invoke(I("Windows.Devices.Bluetooth.IBluetoothLEDevice3").slotOf("GetGattServicesAsync", 1), HR_I_A, 1 /*Uncached*/, pp));
    COMObject sres = (COMObject) as.await(new COMObject(pp.get(ValueLayout.ADDRESS,0), ar), G+"GattDeviceServicesResult", 30000);
    int sst = i32(sres, G+"IGattDeviceServicesResult", "get_Status");
    List<COMObject> svcs = list(obj(sres, G+"IGattDeviceServicesResult", "get_Services"), G+"GattDeviceService");
    log("GetGattServicesAsync(Uncached): status " + sst + " (0 Success), " + svcs.size() + " services, connection status " + i32(dev, "Windows.Devices.Bluetooth.IBluetoothLEDevice", "get_ConnectionStatus"));
    COMObject notif = null; int readOk = 0, readFail = 0;
    for (COMObject s : svcs) {
      UUID su = uuid(s, G+"IGattDeviceService");
      COMObject s3 = qi(s, G+"IGattDeviceService3");
      COMRuntime.checkHResult((int) s3.invoke(I(G+"IGattDeviceService3").slotOf("GetCharacteristicsAsync", 1), HR_I_A, 1, pp)); s3.release();
      COMObject cres = (COMObject) as.await(new COMObject(pp.get(ValueLayout.ADDRESS,0), ar), G+"GattCharacteristicsResult", 15000);
      List<COMObject> chars = list(obj(cres, G+"IGattCharacteristicsResult", "get_Characteristics"), G+"GattCharacteristic");
      log("  service " + su + " (status " + i32(cres, G+"IGattCharacteristicsResult", "get_Status") + ")");
      for (COMObject c : chars) {
        UUID cu = uuid(c, G+"IGattCharacteristic"); int p = i32(c, G+"IGattCharacteristic", "get_CharacteristicProperties");
        String val = "";
        if ((p & 2) != 0) {
          COMObject ci = qi(c, G+"IGattCharacteristic");
          COMRuntime.checkHResult((int) ci.invoke(I(G+"IGattCharacteristic").slotOf("ReadValueAsync"), HR_A, pp)); ci.release();
          COMObject rr = (COMObject) as.await(new COMObject(pp.get(ValueLayout.ADDRESS,0), ar), G+"GattReadResult", 10000);
          int rs = i32(rr, G+"IGattReadResult", "get_Status");
          byte[] b = rs==0 ? WinRTBuffer.toBytes(r, obj(rr, G+"IGattReadResult", "get_Value")) : new byte[0];
          if (rs == 0) readOk++; else readFail++;
          val = " read status " + rs + " = " + HexFormat.of().formatHex(b) + " \"" + new String(b, StandardCharsets.UTF_8).replaceAll("\\p{Cntrl}", ".") + "\"";
        }
        log("    char " + cu + " [" + props(p) + "]" + val);
        if (notif == null && (p & 0x10) != 0) notif = c;
      }
    }
    boolean ok = sst == 0 && !svcs.isEmpty() && readFail == 0;
    if (notif != null) {
      COMObject tx = notif;
      BlockingQueue<String> got = new LinkedBlockingQueue<>();
      WinRTEvent ev = WinRTEvent.subscribe(r, tx, G+"IGattCharacteristic", "ValueChanged",
        "Windows.Foundation.TypedEventHandler<"+G+"GattCharacteristic, "+G+"GattValueChangedEventArgs>",
        args -> { COMObject e = new COMObject((MemorySegment) args[1], ar);
          COMObject b = obj(e, G+"IGattValueChangedEventArgs", "get_CharacteristicValue");
          got.add(HexFormat.of().formatHex(WinRTBuffer.toBytes(r, b))); b.release(); });
      COMObject txi = qi(tx, G+"IGattCharacteristic");
      COMRuntime.checkHResult((int) txi.invoke(I(G+"IGattCharacteristic").slotOf("WriteClientCharacteristicConfigurationDescriptorAsync"), HR_I_A, 1 /*Notify*/, pp));
      Object on = as.await(new COMObject(pp.get(ValueLayout.ADDRESS,0), ar), G+"GattCommunicationStatus", 10000);
      log("notifications on " + uuid(tx, G+"IGattCharacteristic") + ": " + on + " (0 Success); listening 3 s");
      ok &= Integer.valueOf(0).equals(on);
      String v; long end = System.currentTimeMillis() + 3000;
      while ((v = got.poll(Math.max(1, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS)) != null) log("  notification " + v);
      COMRuntime.checkHResult((int) txi.invoke(I(G+"IGattCharacteristic").slotOf("WriteClientCharacteristicConfigurationDescriptorAsync"), HR_I_A, 0, pp));
      log("notifications off: " + as.await(new COMObject(pp.get(ValueLayout.ADDRESS,0), ar), G+"GattCommunicationStatus", 10000));
      ev.close(); txi.release();
    }
    // cleanup: closing the services and the device drops the connection
    for (COMObject s : svcs) close(s);
    close(dev);
    Thread.sleep(1500);
    log("closed");
    r.close();
    System.out.println("RESULT " + (ok ? "pass" : "FAIL") + " services=" + svcs.size() + " reads ok=" + readOk + " failed=" + readFail);
    if (!ok) System.exit(1);
  }
}
