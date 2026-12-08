using System;
using System.Runtime.InteropServices;
using System.Threading;

namespace LectureCam
{
    /// <summary>
    /// The computer's sound (whatever plays on the speakers or headphones), taken straight from Windows (WASAPI loopback).
    /// The recorder uses it when the screen-share dialog didn't include the sound (a window was picked, or
    /// "Share system audio" wasn't ticked), so "Record the computer's sound" works either way.
    /// The page mixes it with the microphone and records it with the screen. Nothing leaves the PC.
    ///
    /// Page → host:  loop:start   loop:stop
    /// Host → page:  loop:on:RATE   loop:d:BASE64 (16-bit mono, little-endian, at RATE)   loop:err:MESSAGE
    /// If the speakers change while recording (headphones plugged in), it follows the new ones and keeps the first rate.
    /// </summary>
    public partial class MainForm
    {
        private Thread loopThread;
        private volatile bool loopStop;

        private void OnLoopMessage(string msg)
        {
            if (msg == "loop:start") StartLoop();
            else if (msg == "loop:stop") StopLoop();
        }

        private void LoopPost(string s)
        {
            try { BeginInvoke((Action)(() => { try { web.CoreWebView2?.PostWebMessageAsString(s); } catch { } })); } catch { }
        }

        private void StartLoop()
        {
            StopLoop();
            loopStop = false;
            var t = new Thread(LoopRun) { IsBackground = true, Name = "Computer sound" };
            t.SetApartmentState(ApartmentState.MTA);
            loopThread = t;
            t.Start();
        }

        private void StopLoop()
        {
            loopStop = true;
            var t = loopThread;
            loopThread = null;
            try { if (t != null && t != Thread.CurrentThread) t.Join(1500); } catch { }
        }

        private void LoopRun()
        {
            int pageRate = 0;            // the rate the page was told; kept for the whole recording
            double frac = 0; float prev = 0;
            byte[] acc = new byte[0]; int accN = 0;
            int failures = 0;
            while (!loopStop)
            {
                IMMDeviceEnumerator en = null; IMMDevice dev = null; IAudioClient client = null; IAudioCaptureClient cap = null;
                IntPtr fmt = IntPtr.Zero;
                try
                {
                    en = (IMMDeviceEnumerator)new MMDeviceEnumeratorCom();
                    Check(en.GetDefaultAudioEndpoint(0 /* render */, 0 /* console */, out dev));
                    Check(dev.GetId(out string devId));
                    Guid iid = typeof(IAudioClient).GUID;
                    Check(dev.Activate(ref iid, 0x17 /* CLSCTX_ALL */, IntPtr.Zero, out object o));
                    client = (IAudioClient)o;
                    Check(client.GetMixFormat(out fmt));
                    var wf = (WaveFormatEx)Marshal.PtrToStructure(fmt, typeof(WaveFormatEx));
                    int ch = Math.Max(1, (int)wf.nChannels), rate = (int)wf.nSamplesPerSec, block = wf.nBlockAlign, size = block / ch;
                    bool isFloat = wf.wFormatTag == 3;
                    if (wf.wFormatTag == 0xFFFE && wf.cbSize >= 22)
                    {
                        byte[] g = new byte[16];
                        Marshal.Copy(IntPtr.Add(fmt, 24), g, 0, 16);
                        isFloat = new Guid(g) == new Guid("00000003-0000-0010-8000-00aa00389b71");
                    }
                    if (isFloat ? size != 4 : (size != 2 && size != 3 && size != 4))
                        throw new Exception("this sound format isn't supported (" + wf.wBitsPerSample + "-bit)");
                    Check(client.Initialize(0 /* shared */, 0x00020000 /* loopback */, 2000000 /* 200 ms */, 0, fmt, IntPtr.Zero));
                    Guid iidc = typeof(IAudioCaptureClient).GUID;
                    Check(client.GetService(ref iidc, out object c2));
                    cap = (IAudioCaptureClient)c2;
                    Check(client.Start());
                    if (pageRate == 0) { pageRate = rate; acc = new byte[pageRate * 2]; LoopPost("loop:on:" + pageRate); }
                    failures = 0;
                    double step = (double)rate / pageRate;   // input samples per output sample
                    byte[] raw = new byte[0];
                    float[] mono = new float[0];
                    int sendAt = pageRate / 10;               // bytes for 50 ms of 16-bit sound
                    long lastCheck = Environment.TickCount;

                    while (!loopStop)
                    {
                        Thread.Sleep(10);
                        while (!loopStop)
                        {
                            int hr = cap.GetNextPacketSize(out uint packet);
                            if (hr < 0) throw new Exception("the sound device stopped (" + hr.ToString("X8") + ")");
                            if (packet == 0) break;
                            hr = cap.GetBuffer(out IntPtr data, out uint frames, out uint flags, out ulong p1, out ulong p2);
                            if (hr < 0) throw new Exception("the sound device stopped (" + hr.ToString("X8") + ")");
                            int n = (int)frames;
                            if (mono.Length < n) mono = new float[n * 2];
                            if ((flags & 2) != 0 || n == 0) Array.Clear(mono, 0, n);   // AUDCLNT_BUFFERFLAGS_SILENT
                            else
                            {
                                int bytes = n * block;
                                if (raw.Length < bytes) raw = new byte[bytes * 2];
                                Marshal.Copy(data, raw, 0, bytes);
                                for (int f = 0; f < n; f++)
                                {
                                    float s = 0;
                                    for (int c = 0; c < ch; c++) s += Sample(raw, f * block + c * size, size, isFloat);
                                    mono[f] = s / ch;
                                }
                            }
                            cap.ReleaseBuffer(frames);

                            // to the page's rate (only differs after the speakers changed), then 16-bit
                            if (rate == pageRate)
                            {
                                for (int f = 0; f < n; f++) Put(ref acc, ref accN, mono[f]);
                                if (n > 0) prev = mono[n - 1];
                            }
                            else if (n > 0)
                            {
                                double pos = frac;   // position in [prev, mono[0..n)]; 0 = prev
                                while (pos < n)
                                {
                                    int i = (int)pos; double t = pos - i;
                                    float a = i == 0 ? prev : mono[i - 1], b = mono[i];
                                    Put(ref acc, ref accN, (float)(a + (b - a) * t));
                                    pos += step;
                                }
                                frac = pos - n; prev = mono[n - 1];
                            }
                            if (accN >= sendAt) { LoopPost("loop:d:" + Convert.ToBase64String(acc, 0, accN)); accN = 0; }
                        }
                        if (accN >= sendAt) { LoopPost("loop:d:" + Convert.ToBase64String(acc, 0, accN)); accN = 0; }

                        // the speakers changed (headphones plugged in or out): follow the new ones
                        if (Environment.TickCount - lastCheck > 1500)
                        {
                            lastCheck = Environment.TickCount;
                            IMMDevice now = null;
                            try
                            {
                                if (en.GetDefaultAudioEndpoint(0, 0, out now) >= 0 && now.GetId(out string nowId) >= 0 && nowId != devId) break;
                            }
                            finally { if (now != null) Marshal.ReleaseComObject(now); }
                        }
                    }
                }
                catch (Exception ex)
                {
                    failures++;
                    if (pageRate == 0 || failures > 5) { LoopPost("loop:err:" + ex.Message.Replace('\n', ' ')); loopStop = true; }
                    else Thread.Sleep(300);   // e.g. the device was unplugged: try the new default one
                }
                finally
                {
                    try { client?.Stop(); } catch { }
                    if (fmt != IntPtr.Zero) Marshal.FreeCoTaskMem(fmt);
                    foreach (object c in new object[] { cap, client, dev, en })
                        try { if (c != null) Marshal.ReleaseComObject(c); } catch { }
                }
            }
        }

        private static void Check(int hr) { if (hr < 0) Marshal.ThrowExceptionForHR(hr); }

        private static float Sample(byte[] b, int at, int size, bool isFloat)
        {
            if (isFloat) return BitConverter.ToSingle(b, at);
            if (size == 2) return BitConverter.ToInt16(b, at) / 32768f;
            if (size == 3) return ((b[at] << 8 | b[at + 1] << 16 | b[at + 2] << 24) >> 8) / 8388608f;
            return BitConverter.ToInt32(b, at) / 2147483648f;
        }

        private static void Put(ref byte[] acc, ref int accN, float s)
        {
            if (accN + 2 > acc.Length) Array.Resize(ref acc, acc.Length * 2 + 2);
            int v = (int)Math.Round(s * 32767f);
            if (v > 32767) v = 32767; else if (v < -32768) v = -32768;
            acc[accN++] = (byte)(v & 0xFF);
            acc[accN++] = (byte)((v >> 8) & 0xFF);
        }

        // ---------- Windows Core Audio (COM) ----------
        [StructLayout(LayoutKind.Sequential, Pack = 2)]
        private struct WaveFormatEx
        {
            public ushort wFormatTag, nChannels;
            public uint nSamplesPerSec, nAvgBytesPerSec;
            public ushort nBlockAlign, wBitsPerSample, cbSize;
        }

        [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
        private class MMDeviceEnumeratorCom { }

        [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IMMDeviceEnumerator
        {
            [PreserveSig] int EnumAudioEndpoints(int dataFlow, int stateMask, out IntPtr devices);
            [PreserveSig] int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice endpoint);
            [PreserveSig] int GetDevice([MarshalAs(UnmanagedType.LPWStr)] string id, out IMMDevice device);
            [PreserveSig] int RegisterEndpointNotificationCallback(IntPtr client);
            [PreserveSig] int UnregisterEndpointNotificationCallback(IntPtr client);
        }

        [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IMMDevice
        {
            [PreserveSig] int Activate(ref Guid iid, int clsCtx, IntPtr activationParams, [MarshalAs(UnmanagedType.IUnknown)] out object iface);
            [PreserveSig] int OpenPropertyStore(int access, out IntPtr properties);
            [PreserveSig] int GetId([MarshalAs(UnmanagedType.LPWStr)] out string id);
            [PreserveSig] int GetState(out int state);
        }

        [ComImport, Guid("1CB9AD4C-DBFA-4c32-B178-C2F568A703B2"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IAudioClient
        {
            [PreserveSig] int Initialize(int shareMode, int streamFlags, long bufferDuration, long periodicity, IntPtr format, IntPtr sessionGuid);
            [PreserveSig] int GetBufferSize(out uint frames);
            [PreserveSig] int GetStreamLatency(out long latency);
            [PreserveSig] int GetCurrentPadding(out uint frames);
            [PreserveSig] int IsFormatSupported(int shareMode, IntPtr format, out IntPtr closest);
            [PreserveSig] int GetMixFormat(out IntPtr format);
            [PreserveSig] int GetDevicePeriod(out long defaultPeriod, out long minimumPeriod);
            [PreserveSig] int Start();
            [PreserveSig] int Stop();
            [PreserveSig] int Reset();
            [PreserveSig] int SetEventHandle(IntPtr handle);
            [PreserveSig] int GetService(ref Guid iid, [MarshalAs(UnmanagedType.IUnknown)] out object service);
        }

        [ComImport, Guid("C8ADBD64-E71E-48a0-A4DE-185C395CD317"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IAudioCaptureClient
        {
            [PreserveSig] int GetBuffer(out IntPtr data, out uint frames, out uint flags, out ulong devicePosition, out ulong qpcPosition);
            [PreserveSig] int ReleaseBuffer(uint frames);
            [PreserveSig] int GetNextPacketSize(out uint frames);
        }
    }
}
