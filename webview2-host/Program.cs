using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using Microsoft.Web.WebView2.Core;

namespace SmartTube.WebView2Host;

/// <summary>
/// Hosts genuine Microsoft Edge WebView2 views for the Java engine, which drives them as Android WebViews.
/// No DevTools protocol, no automation switches: each view is a plain embedded WebView2 in a window that
/// is never shown, with its own profile folder (--user-data).
///
/// Protocol: one JSON object per line.
///   stdin  {"id":1,"op":"create"}                                  -> {"re":1,"view":7}
///          {"id":2,"op":"addScript","view":7,"script":"..."}       -> {"re":2}  (runs now and on every new document)
///          {"id":3,"op":"loadHtml","view":7,"url":"https://www.youtube.com/","html":"...","block":true} -> {"re":3}
///          {"id":4,"op":"navigate","view":7,"url":"..."}          -> {"re":4}
///          {"id":5,"op":"eval","view":7,"script":"1+1"}           -> {"re":5,"result":"2"}  (result is JSON text)
///          {"id":6,"op":"userAgent","view":7,"ua":"..."}          -> {"re":6}
///          {"id":7,"op":"destroy","view":7}                       -> {"re":7}
///   stdout {"re":N,"error":"..."} on failure, and events:
///          {"ev":"ready","version":"..."}                      once the runtime is up
///          {"ev":"message","view":7,"data":{...}}              chrome.webview.postMessage(data)
///          {"ev":"loaded","view":7,"ok":true}                  navigation completed
///          {"ev":"crashed","view":7,"kind":"RenderProcessExited"}
/// </summary>
internal static class Program
{
    private static readonly object StdoutLock = new();
    private static readonly Stream Stdout = Console.OpenStandardOutput();
    private static readonly Dictionary<int, View> Views = new();
    private static Control _ui = null!;
    private static CoreWebView2Environment? _env;
    private static string _userData = "";
    private static int _nextView = 1;

    [STAThread]
    private static int Main(string[] args)
    {
        for (int i = 0; i < args.Length - 1; i++)
            if (args[i] == "--user-data") _userData = args[i + 1];
        if (_userData.Length == 0)
            _userData = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "SmartTube", "webview2");
        Directory.CreateDirectory(_userData);

        Application.SetHighDpiMode(HighDpiMode.PerMonitorV2);
        _ui = new Control();
        _ui.CreateControl();
        _ = _ui.Handle; // the UI thread's message loop target

        new Thread(ReadRequests) { IsBackground = true, Name = "stdin" }.Start();
        _ui.BeginInvoke(async () =>
        {
            try
            {
                _env = await CoreWebView2Environment.CreateAsync(null, _userData);
                Emit(new JsonObject { ["ev"] = "ready", ["version"] = _env.BrowserVersionString });
            }
            catch (Exception e)
            {
                Emit(new JsonObject { ["ev"] = "fatal", ["error"] = e.Message });
                Application.Exit();
            }
        });
        Application.Run();
        return 0;
    }

    private static void ReadRequests()
    {
        using var reader = new StreamReader(Console.OpenStandardInput(), new UTF8Encoding(false));
        string? line;
        while ((line = reader.ReadLine()) != null)
        {
            if (line.Length == 0) continue;
            JsonObject req;
            try { req = JsonNode.Parse(line)!.AsObject(); }
            catch { continue; }
            _ui.BeginInvoke(() => Handle(req));
        }
        _ui.BeginInvoke(Application.Exit); // the engine went away
    }

    private static async void Handle(JsonObject req)
    {
        int id = req["id"]?.GetValue<int>() ?? 0;
        var reply = new JsonObject { ["re"] = id };
        try
        {
            string op = req["op"]!.GetValue<string>();
            if (op == "create")
            {
                while (_env == null) await Task.Delay(20);
                var view = await View.Create(_env, _nextView++);
                Views[view.Id] = view;
                reply["view"] = view.Id;
            }
            else
            {
                int viewId = req["view"]!.GetValue<int>();
                if (!Views.TryGetValue(viewId, out var view)) throw new InvalidOperationException("no view " + viewId);
                switch (op)
                {
                    case "addScript": await view.AddScript(Str(req, "script")); break;
                    case "loadHtml": view.LoadHtml(Str(req, "url"), Str(req, "html"), req["block"]?.GetValue<bool>() ?? false); break;
                    case "navigate": view.Navigate(Str(req, "url")); break;
                    case "eval": reply["result"] = await view.Core.ExecuteScriptAsync(Str(req, "script")); break;
                    case "userAgent": view.Core.Settings.UserAgent = Str(req, "ua"); break;
                    case "destroy": Views.Remove(viewId); view.Close(); break;
                    default: throw new InvalidOperationException("unknown op " + op);
                }
            }
        }
        catch (Exception e)
        {
            reply["error"] = e.Message;
        }
        Emit(reply);
    }

    private static string Str(JsonObject o, string key) => o[key]?.GetValue<string>() ?? "";

    internal static void Emit(JsonObject msg)
    {
        byte[] bytes = Encoding.UTF8.GetBytes(msg.ToJsonString() + "\n");
        lock (StdoutLock)
        {
            Stdout.Write(bytes);
            Stdout.Flush();
        }
    }

    private sealed class View
    {
        public readonly int Id;
        private readonly Form _window;
        private readonly CoreWebView2Controller _controller;
        private readonly CoreWebView2Environment _env;
        public CoreWebView2 Core => _controller.CoreWebView2;
        private string? _htmlUrl;
        private string? _html;
        private bool _blockNetwork;

        private View(int id, Form window, CoreWebView2Controller controller, CoreWebView2Environment env)
        {
            Id = id;
            _window = window;
            _controller = controller;
            _env = env;
        }

        public static async Task<View> Create(CoreWebView2Environment env, int id)
        {
            // A normal top-level window that is simply never shown, like an off-screen Android WebView.
            var window = new Form { Width = 1280, Height = 720, ShowInTaskbar = false, Text = "SmartTube WebView " + id };
            _ = window.Handle;
            var controller = await env.CreateCoreWebView2ControllerAsync(window.Handle);
            controller.Bounds = new System.Drawing.Rectangle(0, 0, 1280, 720);
            controller.IsVisible = true;
            var view = new View(id, window, controller, env);
            view.Wire();
            return view;
        }

        private void Wire()
        {
            var core = Core;
            core.WebMessageReceived += (_, e) =>
                Emit(new JsonObject { ["ev"] = "message", ["view"] = Id, ["data"] = JsonNode.Parse(e.WebMessageAsJson) });
            core.NavigationCompleted += (_, e) =>
                Emit(new JsonObject { ["ev"] = "loaded", ["view"] = Id, ["ok"] = e.IsSuccess, ["status"] = e.WebErrorStatus.ToString() });
            core.ProcessFailed += (_, e) =>
                Emit(new JsonObject { ["ev"] = "crashed", ["view"] = Id, ["kind"] = e.ProcessFailedKind.ToString() });
            core.AddWebResourceRequestedFilter("*", CoreWebView2WebResourceContext.All);
            core.WebResourceRequested += OnRequest;
        }

        public async Task AddScript(string script)
        {
            await Core.AddScriptToExecuteOnDocumentCreatedAsync(script);
            await Core.ExecuteScriptAsync(script);
        }

        public void LoadHtml(string url, string html, bool block)
        {
            _htmlUrl = url;
            _html = html;
            _blockNetwork = block;
            Core.Navigate(url);
        }

        public void Navigate(string url)
        {
            _htmlUrl = null;
            _html = null;
            Core.Navigate(url);
        }

        /// <summary>Serves the page's HTML at its base URL (Android's loadDataWithBaseURL); blocks the rest if asked.</summary>
        private void OnRequest(object? sender, CoreWebView2WebResourceRequestedEventArgs e)
        {
            string uri = e.Request.Uri;
            if (_html != null && uri == _htmlUrl)
            {
                var body = new MemoryStream(Encoding.UTF8.GetBytes(_html));
                e.Response = _env.CreateWebResourceResponse(body, 200, "OK", "Content-Type: text/html; charset=utf-8");
            }
            else if (_blockNetwork && (uri.StartsWith("http:") || uri.StartsWith("https:")))
            {
                e.Response = _env.CreateWebResourceResponse(null, 403, "Blocked", "");
            }
        }

        public void Close()
        {
            _controller.Close();
            _window.Dispose();
        }
    }
}
