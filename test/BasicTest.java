/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.test;

import jcom.com.*;
import jcom.winrt.*;
import jcom.winmd.*;
import java.lang.foreign.*;
import java.nio.file.Path;
import java.util.*;

/**
 * COM basics on Windows: RoInitialize, HSTRING, activation, IInspectable, QueryInterface,
 * COMMethod, WinRTProxy, factory activation, error HRESULTs.
 *
 * Usage: java --enable-native-access=ALL-UNNAMED -cp &lt;classes&gt; jcom.test.BasicTest [path/to/Windows.winmd]
 */
public class BasicTest {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok, Object info) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + " : " + info);
        if (ok) pass++; else fail++;
    }
    static final FunctionDescriptor HR_ADDR = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
    static final FunctionDescriptor HR_ADDR_ADDR = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS);

    public interface IWatcher { int get_Status(MemorySegment pStatus); }

    static byte[] guidBytes(UUID u) {
        byte[] b = new byte[16]; long m = u.getMostSignificantBits(), l = u.getLeastSignificantBits();
        int d1 = (int)(m >>> 32); short d2 = (short)(m >>> 16), d3 = (short)m;
        b[0]=(byte)d1; b[1]=(byte)(d1>>>8); b[2]=(byte)(d1>>>16); b[3]=(byte)(d1>>>24);
        b[4]=(byte)d2; b[5]=(byte)(d2>>>8); b[6]=(byte)d3; b[7]=(byte)(d3>>>8);
        for (int i=0;i<8;i++) b[8+i]=(byte)(l>>>(56-8*i));
        return b;
    }

    public static void main(String[] a) throws Throwable {
        WinRTResolver r = (a.length > 0 ? WinRTResolver.create(Path.of(a[0])) : WinRTResolver.create());
        Arena ar = r.arena();
        check("RoInitialize", true, "ok");

        // 1. HSTRING round trip
        try {
            String s = "Héllo jcom ✓ 123";
            MemorySegment hs = COMRuntime.createHString(s, ar);
            String back = COMRuntime.hstringToString(hs, ar);
            COMRuntime.deleteHString(hs);
            check("HSTRING round trip", s.equals(back), back);
        } catch (Throwable t) { check("HSTRING round trip", false, t); }

        // 2. Activate watcher + IInspectable
        IInspectable w = null;
        String WCLS = "Windows.Devices.Bluetooth.Advertisement.BluetoothLEAdvertisementWatcher";
        try {
            w = r.activate(WCLS);
            String cn = w.getRuntimeClassName();
            check("activate + GetRuntimeClassName", WCLS.equals(cn), cn);
            check("GetTrustLevel", true, w.getTrustLevel());
            UUID[] iids = w.getIids();
            check("GetIids", iids.length > 0, Arrays.toString(iids));
        } catch (Throwable t) { check("activate watcher", false, t); t.printStackTrace(); }

        // 3. QI by winmd name + manual slot call
        String WIF = "Windows.Devices.Bluetooth.Advertisement.IBluetoothLEAdvertisementWatcher";
        if (w != null) try {
            COMObject wi = r.queryInterface(w, WIF);
            check("QI IBluetoothLEAdvertisementWatcher", wi != null, wi);
            COMMethod m = r.method(WIF, "get_Status", HR_ADDR);
            MemorySegment p = ar.allocate(ValueLayout.JAVA_INT);
            m.invokeChecked(wi, p);
            check("get_Status via COMMethod (expect 0=Created)", p.get(ValueLayout.JAVA_INT,0)==0, p.get(ValueLayout.JAVA_INT,0) + " slot " + m.slot());
            // 4. proxy
            IWatcher px = WinRTProxy.create(wi, IWatcher.class, WIF, r);
            MemorySegment p2 = ar.allocate(ValueLayout.JAVA_INT);
            int hr = px.get_Status(p2);
            check("get_Status via WinRTProxy", hr==0 && p2.get(ValueLayout.JAVA_INT,0)==0, "hr="+hr+" v="+p2.get(ValueLayout.JAVA_INT,0) + " " + px);
            // QI for something unsupported -> null
            COMObject none = r.queryInterface(w, "Windows.Foundation.IUriRuntimeClass");
            check("QI unsupported -> null", none == null, none);
            wi.release();
        } catch (Throwable t) { check("watcher calls", false, t); t.printStackTrace(); }

        // 5. Factory activation with HSTRING in/out: Uri
        try {
            WinMDInterface fi = r.winmd().getInterface("Windows.Foundation.IUriRuntimeClassFactory");
            COMObject fac = new COMObject(COMRuntime.getActivationFactory("Windows.Foundation.Uri", guidBytes(fi.guid), ar), ar);
            MemorySegment hs = COMRuntime.createHString("https://example.com:8080/a/b?x=1", ar);
            MemorySegment pp = ar.allocate(ValueLayout.ADDRESS);
            int hr = (int) fac.invoke(fi.slotOf("CreateUri"), HR_ADDR_ADDR, hs, pp);
            COMRuntime.deleteHString(hs);
            COMRuntime.checkHResult(hr);
            COMObject uri = new COMObject(pp.get(ValueLayout.ADDRESS,0), ar);
            COMObject ui = r.queryInterface(uri, "Windows.Foundation.IUriRuntimeClass");
            MemorySegment ph = ar.allocate(ValueLayout.ADDRESS);
            hr = (int) ui.invoke(r.winmd().getInterface("Windows.Foundation.IUriRuntimeClass").slotOf("get_Host"), HR_ADDR, ph);
            COMRuntime.checkHResult(hr);
            String host = COMRuntime.hstringToString(ph.get(ValueLayout.ADDRESS,0), ar);
            MemorySegment pport = ar.allocate(ValueLayout.JAVA_INT);
            ui.invoke(r.winmd().getInterface("Windows.Foundation.IUriRuntimeClass").slotOf("get_Port"), HR_ADDR, pport);
            check("Uri factory + get_Host/get_Port", "example.com".equals(host) && pport.get(ValueLayout.JAVA_INT,0)==8080, host + ":" + pport.get(ValueLayout.JAVA_INT,0));
            ui.release(); uri.release(); fac.release();
        } catch (Throwable t) { check("Uri factory", false, t); t.printStackTrace(); }

        // 5b. IBuffer round trip (WinRTBuffer)
        try {
            boolean ok = true; StringBuilder info = new StringBuilder();
            for (int n : new int[]{0, 1, 20, 512}) {
                byte[] data = new byte[n];
                for (int i = 0; i < n; i++) data[i] = (byte) (i * 7 + 3);
                COMObject buf = WinRTBuffer.create(r, data);
                byte[] back = WinRTBuffer.toBytes(r, buf);
                buf.release();
                ok &= Arrays.equals(data, back);
                info.append(n).append("->").append(back.length).append(' ');
            }
            check("IBuffer create/toBytes round trip", ok, info.toString().trim());
        } catch (Throwable t) { check("IBuffer", false, t); t.printStackTrace(); }

        // 6. Error path
        try { r.activate("Windows.Does.Not.Exist"); check("bad class -> exception", false, "no exception"); }
        catch (WinRTException e) { check("bad class -> WinRTException", true, e.getMessage()); }
        catch (Throwable t) { check("bad class -> WinRTException", false, t); }

        if (w != null) w.release();
        r.close();
        System.out.println("RESULT pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }
}
