/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.test;

import jcom.com.*; import jcom.winrt.*; import jcom.winmd.*;
import java.lang.foreign.*; import java.nio.file.Path; import java.util.*;
/**
 * Parameterized IIDs on Windows: async objects accept the computed IAsyncOperation&lt;T&gt; IIDs.
 *
 * Usage: java --enable-native-access=ALL-UNNAMED -cp &lt;classes&gt; jcom.test.IidTest [path/to/Windows.winmd]
 */
public class IidTest {
  static int pass=0, fail=0;
  static void check(String n, boolean ok, Object i){ System.out.println((ok?"PASS ":"FAIL ")+n+" : "+i); if(ok)pass++; else fail++; }
  static byte[] gb(UUID u){ byte[] b=new byte[16]; long m=u.getMostSignificantBits(), l=u.getLeastSignificantBits();
    int d1=(int)(m>>>32); short d2=(short)(m>>>16), d3=(short)m;
    b[0]=(byte)d1;b[1]=(byte)(d1>>>8);b[2]=(byte)(d1>>>16);b[3]=(byte)(d1>>>24);b[4]=(byte)d2;b[5]=(byte)(d2>>>8);b[6]=(byte)d3;b[7]=(byte)(d3>>>8);
    for(int i=0;i<8;i++)b[8+i]=(byte)(l>>>(56-8*i)); return b; }
  static final FunctionDescriptor HR_A = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
  public static void main(String[] a) throws Throwable {
    WinRTResolver r = (a.length > 0 ? WinRTResolver.create(Path.of(a[0])) : WinRTResolver.create()); Arena ar = r.arena();
    // 1. DeviceInformation.FindAllAsync() -> IAsyncOperation<DeviceInformationCollection>
    try {
      String SI = "Windows.Devices.Enumeration.IDeviceInformationStatics";
      COMObject st = new COMObject(COMRuntime.getActivationFactory("Windows.Devices.Enumeration.DeviceInformation", gb(r.iid(SI))), ar);
      UUID opIid = r.iid("Windows.Foundation.IAsyncOperation<Windows.Devices.Enumeration.DeviceInformationCollection>");
      MemorySegment pp = ar.allocate(ValueLayout.ADDRESS);
      COMRuntime.checkHResult((int) st.invoke(r.winmd().getInterface(SI).slotOf("FindAllAsync"), HR_A, pp));
      COMObject op = new COMObject(pp.get(ValueLayout.ADDRESS,0), ar);
      COMObject q = op.queryInterface(opIid);
      check("QI IAsyncOperation<DeviceInformationCollection> " + opIid, q != null, q);
      COMObject wrong = op.queryInterface(r.iid("Windows.Foundation.IAsyncOperation<Windows.Devices.Bluetooth.BluetoothAdapter>"));
      check("QI with a different T -> null", wrong == null, wrong);
      if (q!=null) q.release(); op.release();
      // full async path: call again and wait with WinRTAsync
      pp = ar.allocate(ValueLayout.ADDRESS);
      COMRuntime.checkHResult((int) st.invoke(r.winmd().getInterface(SI).slotOf("FindAllAsync"), HR_A, pp));
      COMObject op2 = new COMObject(pp.get(ValueLayout.ADDRESS,0), ar);
      COMObject coll = (COMObject) new WinRTAsync(r).await(op2, "Windows.Devices.Enumeration.DeviceInformationCollection", 10_000);
      op2.release();
      COMObject vv = coll.queryInterface(r.iid("Windows.Foundation.Collections.IVectorView<Windows.Devices.Enumeration.DeviceInformation>"));
      MemorySegment pn = ar.allocate(ValueLayout.JAVA_INT);
      COMRuntime.checkHResult((int) vv.invoke(r.winmd().getInterface("Windows.Foundation.Collections.IVectorView`1").slotOf("get_Size"), HR_A, pn));
      check("WinRTAsync FindAllAsync + IVectorView<DeviceInformation>.get_Size", pn.get(ValueLayout.JAVA_INT,0) > 0, pn.get(ValueLayout.JAVA_INT,0) + " devices");
      vv.release(); coll.release(); st.release();
    } catch (Throwable t) { check("FindAllAsync", false, t); t.printStackTrace(); }
    // 2. BluetoothAdapter.GetDefaultAsync() -> IAsyncOperation<BluetoothAdapter>
    try {
      String SI = "Windows.Devices.Bluetooth.IBluetoothAdapterStatics";
      COMObject st = new COMObject(COMRuntime.getActivationFactory("Windows.Devices.Bluetooth.BluetoothAdapter", gb(r.iid(SI))), ar);
      UUID opIid = r.iid("Windows.Foundation.IAsyncOperation<Windows.Devices.Bluetooth.BluetoothAdapter>");
      MemorySegment pp = ar.allocate(ValueLayout.ADDRESS);
      COMRuntime.checkHResult((int) st.invoke(r.winmd().getInterface(SI).slotOf("GetDefaultAsync"), HR_A, pp));
      COMObject op = new COMObject(pp.get(ValueLayout.ADDRESS,0), ar);
      COMObject q = op.queryInterface(opIid);
      check("QI IAsyncOperation<BluetoothAdapter> " + opIid, q != null, q);
      if (q!=null) q.release(); op.release();
      pp = ar.allocate(ValueLayout.ADDRESS);
      COMRuntime.checkHResult((int) st.invoke(r.winmd().getInterface(SI).slotOf("GetDefaultAsync"), HR_A, pp));
      COMObject op2 = new COMObject(pp.get(ValueLayout.ADDRESS,0), ar);
      Object ad = new WinRTAsync(r).await(op2, "Windows.Devices.Bluetooth.BluetoothAdapter", 10_000);
      op2.release();
      check("GetDefaultAsync result (null without a Bluetooth adapter)", true, ad == null ? "null adapter" : "adapter " + ad);
      st.release();
    } catch (Throwable t) { check("GetDefaultAsync", false, t); t.printStackTrace(); }
    r.close();
    System.out.println("RESULT pass="+pass+" fail="+fail);
    if (fail > 0) System.exit(1);
  }
}
