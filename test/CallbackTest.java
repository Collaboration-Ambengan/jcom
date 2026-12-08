/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.test;

import jcom.com.*; import jcom.winrt.*; import jcom.winmd.*;
import java.lang.foreign.*; import java.nio.file.Path; import java.util.*; import java.util.concurrent.*;
/**
 * Callbacks on Windows: JavaDelegate, WinRTAsync, WinRTEvent, thread-pool upcalls, lifetime.
 * Pass --radio to also run the tests that need a Bluetooth radio and an advertiser nearby.
 *
 * Usage: java --enable-native-access=ALL-UNNAMED -cp &lt;classes&gt; jcom.test.CallbackTest [--radio] [path/to/Windows.winmd]
 */
public class CallbackTest {
  static int pass=0, fail=0;
  static void check(String n, boolean ok, Object i){ System.out.println((ok?"PASS ":"FAIL ")+n+" : "+i); if(ok)pass++; else fail++; }
  static byte[] gb(UUID u){ byte[] b=new byte[16]; long m=u.getMostSignificantBits(), l=u.getLeastSignificantBits();
    int d1=(int)(m>>>32); short d2=(short)(m>>>16), d3=(short)m;
    b[0]=(byte)d1;b[1]=(byte)(d1>>>8);b[2]=(byte)(d1>>>16);b[3]=(byte)(d1>>>24);b[4]=(byte)d2;b[5]=(byte)(d2>>>8);b[6]=(byte)d3;b[7]=(byte)(d3>>>8);
    for(int i=0;i<8;i++)b[8+i]=(byte)(l>>>(56-8*i)); return b; }
  static final FunctionDescriptor HR_A = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
  static final FunctionDescriptor HR_AA = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
  static WinRTResolver r; static Arena ar;
  static COMObject statics(String cls, String si){ return new COMObject(COMRuntime.getActivationFactory(cls, gb(r.iid(si)), ar), ar); }
  static COMObject call0(COMObject o, String iface, String m) throws Throwable {
    MemorySegment pp = ar.allocate(ValueLayout.ADDRESS);
    COMRuntime.checkHResult((int) o.invoke(r.winmd().getInterface(iface).slotOf(m), HR_A, pp));
    return new COMObject(pp.get(ValueLayout.ADDRESS,0), ar); }
  public static void main(String[] a) throws Throwable {
    boolean radio = false; String winmd = null;
    for (String x : a) { if (x.equals("--radio")) radio = true; else winmd = x; }
    r = (winmd != null ? WinRTResolver.create(Path.of(winmd)) : WinRTResolver.create()); ar = r.arena();
    WinRTAsync async = new WinRTAsync(r);
    // 1. JavaDelegate IUnknown seen from native calls
    try {
      UUID iid = r.iid("Windows.Foundation.AsyncActionCompletedHandler");
      JavaDelegate d = new JavaDelegate(iid, List.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT), x -> {});
      COMObject o = new COMObject(d.pointer(), ar);
      COMObject q1 = o.queryInterface(iid), q2 = o.queryInterface(JavaDelegate.IID_IAGILEOBJECT), q3 = o.queryInterface(r.iid("Windows.Foundation.IAsyncInfo"));
      check("JavaDelegate QI own/agile ok, other -> null; refcount 3", q1!=null && q2!=null && q3==null && d.refCount()==3, "rc="+d.refCount());
      q1.release(); q2.release(); o.addRef(); o.release();
      check("JavaDelegate AddRef/Release", d.refCount()==1, "rc="+d.refCount());
      d.release();
    } catch (Throwable t) { check("JavaDelegate IUnknown", false, t); t.printStackTrace(); }
    // 2. Async via Completed handler: reference result
    try {
      String SI="Windows.Devices.Enumeration.IDeviceInformationStatics";
      COMObject st = statics("Windows.Devices.Enumeration.DeviceInformation", SI);
      COMObject op = call0(st, SI, "FindAllAsync");
      long t0=System.nanoTime();
      COMObject coll = (COMObject) async.await(op, "Windows.Devices.Enumeration.DeviceInformationCollection", 10_000);
      long ms=(System.nanoTime()-t0)/1_000_000;
      COMObject vv = coll.queryInterface(r.iid("Windows.Foundation.Collections.IVectorView<Windows.Devices.Enumeration.DeviceInformation>"));
      MemorySegment pn = ar.allocate(ValueLayout.JAVA_INT);
      vv.invoke(r.winmd().getInterface("Windows.Foundation.Collections.IVectorView`1").slotOf("get_Size"), HR_A, pn);
      check("await IAsyncOperation<DeviceInformationCollection>", pn.get(ValueLayout.JAVA_INT,0)>0, pn.get(ValueLayout.JAVA_INT,0)+" devices in "+ms+" ms, thread-free");
      vv.release(); coll.release(); op.release(); st.release();
    } catch (Throwable t) { check("await reference", false, t); t.printStackTrace(); }
    // 3. null reference result
    try {
      String SI="Windows.Devices.Bluetooth.IBluetoothAdapterStatics";
      COMObject st = statics("Windows.Devices.Bluetooth.BluetoothAdapter", SI);
      COMObject op = call0(st, SI, "GetDefaultAsync");
      Object res = async.await(op, "Windows.Devices.Bluetooth.BluetoothAdapter", 10_000);
      check("await IAsyncOperation<BluetoothAdapter>", true, res==null ? "null (no adapter)" : res);
      op.release(); st.release();
    } catch (Throwable t) { check("await null result", false, t); t.printStackTrace(); }
    // 4. enum result
    try {
      String SI="Windows.Devices.Radios.IRadioStatics";
      COMObject st = statics("Windows.Devices.Radios.Radio", SI);
      COMObject op = call0(st, SI, "RequestAccessAsync");
      Object res = async.await(op, "Windows.Devices.Radios.RadioAccessStatus", 10_000);
      check("await IAsyncOperation<RadioAccessStatus> (enum)", res instanceof Integer, res + " (0 Unspecified,1 Allowed,2 DeniedByUser,3 DeniedBySystem)");
      op.release(); st.release();
    } catch (Throwable t) { check("await enum", false, t); t.printStackTrace(); }
    // 5. error result
    try {
      String SI="Windows.Devices.Bluetooth.IBluetoothLEDeviceStatics";
      COMObject st = statics("Windows.Devices.Bluetooth.BluetoothLEDevice", SI);
      MemorySegment hs = COMRuntime.createHString("not-a-device-id", ar), pp = ar.allocate(ValueLayout.ADDRESS);
      int hr = (int) st.invoke(r.winmd().getInterface(SI).slotOf("FromIdAsync"), HR_AA, hs, pp);
      COMRuntime.deleteHString(hs);
      if (hr < 0) check("FromIdAsync(bogus) fails", true, "synchronously, hr=0x"+Integer.toHexString(hr));
      else {
        COMObject op = new COMObject(pp.get(ValueLayout.ADDRESS,0), ar);
        try { Object res = async.await(op, "Windows.Devices.Bluetooth.BluetoothLEDevice", 10_000); check("FromIdAsync(bogus) -> null or error", res==null, res); }
        catch (WinRTException e) { check("FromIdAsync(bogus) -> WinRTException from async error", true, e.getMessage()); }
        op.release();
      }
      st.release();
    } catch (Throwable t) { check("await error", false, t); t.printStackTrace(); }
    if (radio) // needs a Bluetooth radio and an advertiser nearby
    // 6. Events with a radio: watcher Received while scanning, Stopped after Stop()
    try {
      String W="Windows.Devices.Bluetooth.Advertisement.IBluetoothLEAdvertisementWatcher";
      IInspectable w = r.activate("Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementWatcher");
      CompletableFuture<Integer> stopped = new CompletableFuture<>();
      String thread[] = {null};
      java.util.concurrent.atomic.AtomicInteger received = new java.util.concurrent.atomic.AtomicInteger();
      WinRTEvent rev = WinRTEvent.subscribe(r, w, W, "Received",
        "Windows.Foundation.TypedEventHandler<Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementWatcher, Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementReceivedEventArgs>",
        args -> received.incrementAndGet());
      WinRTEvent ev = WinRTEvent.subscribe(r, w, W, "Stopped",
        "Windows.Foundation.TypedEventHandler<Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementWatcher, Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementWatcherStoppedEventArgs>",
        args -> {
          thread[0] = Thread.currentThread().getName();
          COMObject ea = new COMObject((MemorySegment) args[1], ar);
          COMObject sa = r.queryInterface(ea, "Windows.Devices.Bluetooth.Advertisement.IBluetoothLEAdvertisementWatcherStoppedEventArgs");
          MemorySegment pe = ar.allocate(ValueLayout.JAVA_INT);
          sa.invoke(r.winmd().getInterface("Windows.Devices.Bluetooth.Advertisement.IBluetoothLEAdvertisementWatcherStoppedEventArgs").slotOf("get_Error"), HR_A, pe);
          sa.release();
          stopped.complete(pe.get(ValueLayout.JAVA_INT,0)); });
      COMObject wi = r.queryInterface(w, W);
      COMRuntime.checkHResult((int) wi.invoke(r.winmd().getInterface(W).slotOf("Start"), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)));
      Thread.sleep(3000);
      int n = received.get();
      check("event Received while scanning 3 s", n > 0, n + " advertisements");
      COMRuntime.checkHResult((int) wi.invoke(r.winmd().getInterface(W).slotOf("Stop"), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)));
      Integer err = stopped.get(10, TimeUnit.SECONDS);
      check("event Stopped after Stop()", err == 0, "BluetoothError="+err+" on thread '"+thread[0]+"'");
      rev.close(); ev.close(); ev.close();
      check("unsubscribe (twice is harmless)", true, "ok");
      wi.release(); w.release();
    } catch (Throwable t) { check("event", false, t); t.printStackTrace(); }
    // 6b. Event on a generic interface: PropertySet IObservableMap<String,Object>.MapChanged
    try {
      IInspectable ps = r.activate("Windows.Foundation.Collections.PropertySet");
      String OM = "Windows.Foundation.Collections.IObservableMap<String, Object>";
      List<String> seen = new CopyOnWriteArrayList<>();
      WinRTEvent ev = WinRTEvent.subscribe(r, ps, OM, "MapChanged",
        "Windows.Foundation.Collections.MapChangedEventHandler<String, Object>",
        args -> {
          COMObject ea = new COMObject((MemorySegment) args[1], ar);
          COMObject ic = ea.queryInterface(r.iid("Windows.Foundation.Collections.IMapChangedEventArgs<String>"));
          MemorySegment ph = ar.allocate(ValueLayout.ADDRESS);
          ic.invoke(r.winmd().getInterface("Windows.Foundation.Collections.IMapChangedEventArgs`1").slotOf("get_Key"), HR_A, ph);
          seen.add(COMRuntime.hstringToString(ph.get(ValueLayout.ADDRESS,0), ar) + "@" + Thread.currentThread().getName());
          COMRuntime.deleteHString(ph.get(ValueLayout.ADDRESS,0)); ic.release(); });
      COMObject map = ps.queryInterface(r.iid("Windows.Foundation.Collections.IMap<String, Object>"));
      int ins = r.winmd().getInterface("Windows.Foundation.Collections.IMap`2").slotOf("Insert");
      FunctionDescriptor insD = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
      for (String k : new String[]{"alpha","beta"}) { MemorySegment hk = COMRuntime.createHString(k, ar);
        COMRuntime.checkHResult((int) map.invoke(ins, insD, hk, ps.pointer(), ar.allocate(1))); COMRuntime.deleteHString(hk); }
      ev.close();
      MemorySegment hk = COMRuntime.createHString("gamma", ar);
      COMRuntime.checkHResult((int) map.invoke(ins, insD, hk, ps.pointer(), ar.allocate(1))); COMRuntime.deleteHString(hk);
      check("generic-interface event MapChanged, none after unsubscribe", seen.size()==2 && seen.get(0).startsWith("alpha") && seen.get(1).startsWith("beta"), seen);
      map.invoke(r.winmd().getInterface("Windows.Foundation.Collections.IMap`2").slotOf("Clear"), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)); // drop self-references
      map.release(); ps.release();
    } catch (Throwable t) { check("MapChanged", false, t); t.printStackTrace(); }
    // 6c. Delegate called on a Windows thread-pool thread: ThreadPoolTimer.CreateTimer
    try {
      String SI = "Windows.System.Threading.IThreadPoolTimerStatics";
      COMObject st = statics("Windows.System.Threading.ThreadPoolTimer", SI);
      CompletableFuture<String> fired = new CompletableFuture<>();
      JavaDelegate h = new JavaDelegate(r.iid("Windows.System.Threading.TimerElapsedHandler"), List.of(ValueLayout.ADDRESS),
        args -> fired.complete(Thread.currentThread().getName()));
      MemorySegment pp = ar.allocate(ValueLayout.ADDRESS);
      long t0 = System.nanoTime();
      COMRuntime.checkHResult((int) st.invoke(r.winmd().getInterface(SI).slotOf("CreateTimer"),
        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS),
        h.pointer(), 100L * 10_000L /* 100 ms in 100-ns units */, pp));
      h.release();
      String th = fired.get(5, TimeUnit.SECONDS);
      long ms = (System.nanoTime()-t0)/1_000_000;
      check("TimerElapsedHandler on a native thread-pool thread", ms >= 90, "after "+ms+" ms on '"+th+"', delegate refs left: "+h.refCount());
      new COMObject(pp.get(ValueLayout.ADDRESS,0), ar).release(); st.release();
    } catch (Throwable t) { check("ThreadPoolTimer", false, t); t.printStackTrace(); }
    // 7. Lifetime stress: many awaits + GC
    try {
      String SI="Windows.Devices.Bluetooth.IBluetoothAdapterStatics";
      COMObject st = statics("Windows.Devices.Bluetooth.BluetoothAdapter", SI);
      for (int i=0;i<300;i++) { COMObject op = call0(st, SI, "GetDefaultAsync"); async.await(op, "Windows.Devices.Bluetooth.BluetoothAdapter", 10_000); op.release(); if (i%50==0) System.gc(); }
      System.gc(); Thread.sleep(200);
      check("300 awaits with GC, no crash", true, "ok");
      st.release();
    } catch (Throwable t) { check("stress", false, t); t.printStackTrace(); }
    r.close();
    System.out.println("RESULT pass="+pass+" fail="+fail);
    if (fail > 0) System.exit(1);
  }
}
