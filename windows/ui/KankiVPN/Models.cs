using System.Collections.Generic;
using System.Text.Json.Serialization;

namespace KankiVPN
{
    // The service's JSON (windows/service/internal/core, sub, state).

    public sealed class Server
    {
        [JsonPropertyName("id")] public string Id { get; set; } = "";
        [JsonPropertyName("node")] public string Node { get; set; } = "";
        [JsonPropertyName("name")] public string Name { get; set; } = "";
        [JsonPropertyName("proto")] public string Proto { get; set; } = "";
        [JsonPropertyName("cc")] public string? Country { get; set; }
        [JsonPropertyName("city")] public string? City { get; set; }
        [JsonPropertyName("tunnel")] public bool Tunnel { get; set; }
        [JsonPropertyName("lat")] public double Lat { get; set; }
        [JsonPropertyName("lon")] public double Lon { get; set; }
    }

    public sealed class Account
    {
        [JsonPropertyName("username")] public string Username { get; set; } = "";
        [JsonPropertyName("status")] public string Status { get; set; } = "";
        [JsonPropertyName("expires")] public long Expires { get; set; }
        [JsonPropertyName("limit_gb")] public double LimitGb { get; set; }
        [JsonPropertyName("used_gb")] public double UsedGb { get; set; }
        [JsonPropertyName("notice")] public string? Notice { get; set; }
        [JsonPropertyName("support")] public string? Support { get; set; }
        [JsonPropertyName("max_conn")] public int MaxConn { get; set; }
        [JsonPropertyName("online")] public int Online { get; set; }
        [JsonPropertyName("created")] public long Created { get; set; }
        // Go sends an empty list as null
        [JsonPropertyName("servers")] public List<Server> Servers { get => servers; set => servers = value ?? new(); }
        List<Server> servers = new();
    }

    // 1.50 the store (service internal/store): plans, price, TON order, purchase check
    public sealed class Plan
    {
        [JsonPropertyName("id")] public long Id { get; set; }
        [JsonPropertyName("name")] public string Name { get; set; } = "";
        [JsonPropertyName("gb")] public double Gb { get; set; }
        [JsonPropertyName("days")] public int Days { get; set; }
        [JsonPropertyName("users")] public int Users { get; set; }
        [JsonPropertyName("toman")] public long Toman { get; set; }
        [JsonPropertyName("badge")] public string? Badge { get; set; }
    }

    public sealed class Catalog
    {
        [JsonPropertyName("bot")] public string Bot { get; set; } = "";
        [JsonPropertyName("ton_enabled")] public bool TonEnabled { get; set; }
        [JsonPropertyName("toman_enabled")] public bool TomanEnabled { get; set; }
        [JsonPropertyName("plans")] public List<Plan> Plans { get => plans; set => plans = value ?? new(); }
        List<Plan> plans = new();
    }

    public sealed class Quote
    {
        [JsonPropertyName("amount_toman")] public long AmountToman { get; set; }
        [JsonPropertyName("usd_amount")] public double? UsdAmount { get; set; }
        [JsonPropertyName("usd_toman_rate")] public long? UsdTomanRate { get; set; }
        [JsonPropertyName("ton_usd_rate")] public double? TonUsdRate { get; set; }
        [JsonPropertyName("ton_amount")] public string? TonAmount { get; set; }
        [JsonPropertyName("ton_enabled")] public bool TonEnabled { get; set; }
        [JsonPropertyName("discount_pct")] public int DiscountPct { get; set; }
    }

    public sealed class TonOrder
    {
        [JsonPropertyName("order_id")] public string Id { get; set; } = "";
        [JsonPropertyName("ton_amount")] public string TonAmount { get; set; } = "";
        [JsonPropertyName("ton_nano")] public string TonNano { get; set; } = "";
        [JsonPropertyName("wallet")] public string Wallet { get; set; } = "";
        [JsonPropertyName("memo")] public string Memo { get; set; } = "";
        [JsonPropertyName("uri")] public string Uri { get; set; } = "";
    }

    public sealed class CheckResult
    {
        // none, pending, paid, rejected, expired, other_account
        [JsonPropertyName("state")] public string State { get; set; } = "none";
        [JsonPropertyName("kind")] public string? Kind { get; set; }
        // activated or renewed
        [JsonPropertyName("change")] public string? Change { get; set; }
        [JsonPropertyName("account")] public Account? Account { get; set; }
    }

    public sealed class Status
    {
        [JsonPropertyName("state")] public string State { get; set; } = "disconnected";
        [JsonPropertyName("server")] public Server? Server { get; set; }
        [JsonPropertyName("since")] public long Since { get; set; }
        [JsonPropertyName("rx")] public ulong Rx { get; set; }
        [JsonPropertyName("tx")] public ulong Tx { get; set; }
        [JsonPropertyName("handshake")] public long Handshake { get; set; }
        [JsonPropertyName("error")] public string? Error { get; set; }
        [JsonPropertyName("blocked")] public bool Blocked { get; set; }
        [JsonPropertyName("kill_switch")] public bool KillSwitch { get; set; }
        [JsonPropertyName("endpoint")] public string? Endpoint { get; set; }
    }

    public sealed class Settings
    {
        [JsonPropertyName("kill_switch")] public bool KillSwitch { get; set; } = true;
        [JsonPropertyName("block_ipv6")] public bool BlockIPv6 { get; set; } = true;
        [JsonPropertyName("allow_lan")] public bool AllowLan { get; set; } = true;
        [JsonPropertyName("split_mode")] public string SplitMode { get; set; } = "all";
        // Go sends an empty list as null
        [JsonPropertyName("split_list")] public List<string> SplitList { get => splitList; set => splitList = value ?? new(); }
        List<string> splitList = new();
        [JsonPropertyName("dns")] public List<string> Dns { get => dns; set => dns = value ?? new(); }
        List<string> dns = new();
        [JsonPropertyName("auto_connect")] public bool AutoConnect { get; set; }
        [JsonPropertyName("mtu")] public int Mtu { get; set; }
    }
}
