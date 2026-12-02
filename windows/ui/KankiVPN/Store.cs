using System;
using System.Diagnostics;
using System.Globalization;
using System.Linq;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;

namespace KankiVPN
{
    /// <summary>
    /// 1.50 the store (Android StoreUi.kt): plans and the panel's live price, then Tonkeeper (TON) or Toman through the
    /// Telegram bot. Windows has no free trial. The app only asks the service (SYSTEM): the service talks to the panel,
    /// keeps the purchase waiting (sealed), and decides what a paid purchase does; the app never sends a price, a code
    /// or an address, and opens only links that are exactly a Tonkeeper payment or the bot's payment page.
    /// </summary>
    public partial class MainWindow
    {
        Catalog? catalog;
        Plan? storePlan;
        bool storeRenew, storeBusy, checking;
        TonOrder? tonOrder;
        /// <summary>a purchase may be waiting: read it every 5 s while the window is in front, and at once on return</summary>
        bool purchaseWaiting = true;
        readonly DispatcherTimer purchaseTimer = new() { Interval = TimeSpan.FromSeconds(5) };

        static readonly Regex BotLink = new(@"^https://t\.me/[A-Za-z0-9_]{5,32}\?start=pay_[A-Za-z0-9]{22}$", RegexOptions.CultureInvariant);
        static readonly Regex TonLink = new(@"^ton://transfer/[A-Za-z0-9_:-]{48,80}\?amount=[0-9]{1,24}&text=[A-Za-z0-9-]{6,40}$", RegexOptions.CultureInvariant);

        void StoreInit()
        {
            purchaseTimer.Tick += async (_, _) =>
            {
                if (IsActive && purchaseWaiting) await CheckPurchase(false);
            };
            purchaseTimer.Start();
            // back to the window (from Tonkeeper or Telegram): read the purchase at once
            Activated += async (_, _) =>
            {
                if (purchaseWaiting) await CheckPurchase(false);
            };
        }

        static string Ascii(long v) => v.ToString("#,0", CultureInfo.InvariantCulture);

        string PlanLine(Plan p) =>
            $"⁦{Num(p.Gb)} GB⁩ · ⁦{p.Days}⁩ {Strings.T("days")} · ⁦{p.Users}⁩ {Strings.T("users")}";

        // ================================================================ open, steps, close

        async void OpenStore(bool renew)
        {
            if (pipe == null) return;
            storeRenew = renew && account != null;
            storePlan = null;
            tonOrder = null;
            StoreMsg.Text = "";
            DiscountBox.Text = "";
            StoreStep(1);
            StoreSheet.Visibility = Visibility.Visible;
            PlanList.Children.Clear();
            PlanList.Children.Add(new Spinner { Width = 24, Height = 24, Margin = new Thickness(0, 12, 0, 12) });
            try
            {
                catalog = await pipe.Call<Catalog>("store_catalog");
                FillPlans();
            }
            catch (Exception ex)
            {
                PlanList.Children.Clear();
                StoreFail(StoreError(ex));
            }
        }

        void StoreStep(int step)
        {
            StoreStep1.Visibility = step == 1 ? Visibility.Visible : Visibility.Collapsed;
            StoreStep2.Visibility = step == 2 ? Visibility.Visible : Visibility.Collapsed;
            StoreWait.Visibility = step == 3 ? Visibility.Visible : Visibility.Collapsed;
            StoreBackBtn.Visibility = step == 1 ? Visibility.Hidden : Visibility.Visible;
            StoreTitle.Text = Strings.T(step switch
            {
                1 => storeRenew ? "Renew subscription" : "Buy a subscription",
                2 => "Choose how to pay",
                _ => "Waiting for payment",
            });
        }

        void FillPlans()
        {
            PlanList.Children.Clear();
            var plans = catalog?.Plans ?? new();
            if (plans.Count == 0)
            {
                StoreFail(Strings.T("No plan is on sale right now."));
                StoreNextBtn.IsEnabled = false;
                return;
            }
            StoreNextBtn.IsEnabled = true;
            storePlan ??= plans[0];
            foreach (var p in plans)
            {
                var sel = p.Id == storePlan.Id;
                var row = new Border
                {
                    CornerRadius = new CornerRadius(16),
                    Padding = new Thickness(14, 10, 14, 10),
                    Margin = new Thickness(0, 0, 0, 8),
                    BorderThickness = new Thickness(sel ? 1.5 : 1),
                    BorderBrush = Gfx.Solid(Gfx.A(Theme.P.Gold, sel ? 1 : .25)),
                    Background = Gfx.Solid(sel ? Gfx.A(Theme.P.Gold, .10) : Color.FromArgb(0x40, 0, 0, 0)),
                    Cursor = Cursors.Hand,
                    Focusable = true,
                };
                AutomationPropertiesName(row, PlanLine(p));
                var dock = new DockPanel();
                var price = new TextBlock
                {
                    Text = "⁦" + Ascii(p.Toman) + "⁩ " + Strings.T("Toman"),
                    FontSize = 14, FontWeight = FontWeights.Black, Foreground = Gfx.Solid(Theme.P.Gold), VerticalAlignment = VerticalAlignment.Center,
                };
                DockPanel.SetDock(price, Dock.Right);
                dock.Children.Add(price);
                var info = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
                info.Children.Add(new TextBlock { Text = PlanLine(p), FontSize = 14, FontWeight = FontWeights.Bold, Foreground = Gfx.Solid(Theme.P.Text) });
                if (!string.IsNullOrWhiteSpace(p.Badge)) info.Children.Add(new TextBlock { Text = p.Badge, FontSize = 11, Foreground = Gfx.Solid(Theme.P.Gold) });
                dock.Children.Add(info);
                row.Child = dock;
                var plan = p;
                row.MouseLeftButtonUp += (_, _) => { storePlan = plan; FillPlans(); };
                row.KeyDown += (_, e) => { if (e.Key is Key.Enter or Key.Space) { storePlan = plan; FillPlans(); } };
                PlanList.Children.Add(row);
            }
        }

        static void AutomationPropertiesName(UIElement e, string name) => System.Windows.Automation.AutomationProperties.SetName(e, name);

        async void StoreNext_Click(object sender, RoutedEventArgs e)
        {
            if (pipe == null || storePlan == null || storeBusy) return;
            storeBusy = true;
            StoreNextBtn.IsEnabled = false;
            StoreMsg.Text = "";
            try
            {
                var q = await pipe.Call<Quote>("store_quote", new { plan_id = storePlan.Id, discount = DiscountBox.Text.Trim() });
                if (q == null) throw new InvalidOperationException("bad answer");
                ShowQuote(q);
                StoreStep(2);
            }
            catch (Exception ex)
            {
                StoreFail(StoreError(ex));
            }
            storeBusy = false;
            StoreNextBtn.IsEnabled = true;
        }

        void ShowQuote(Quote q)
        {
            QuotePlan.Text = PlanLine(storePlan!);
            QuoteToman.Text = "⁦" + Ascii(q.AmountToman) + "⁩ " + Strings.T("Toman");
            var lines = new System.Collections.Generic.List<string>();
            if (q.DiscountPct > 0) lines.Add(Strings.T("Discount applied:") + " ⁦" + q.DiscountPct + "%⁩");
            if (q.UsdTomanRate is { } u) lines.Add(Strings.T("Dollar:") + " ⁦" + Ascii(u) + "⁩ " + Strings.T("Toman"));
            if (q.TonUsdRate is { } t) lines.Add(Strings.T("Toncoin:") + " ⁦$" + t.ToString("0.###", CultureInfo.InvariantCulture) + "⁩");
            QuoteRates.Text = string.Join(" · ", lines);
            QuoteTon.Text = string.IsNullOrEmpty(q.TonAmount) ? "" : q.TonAmount + " TON";
            var ton = (catalog?.TonEnabled ?? false) && q.TonEnabled;
            PayTonBtn.Visibility = ton ? Visibility.Visible : Visibility.Collapsed;
            PayTomanBtn.Visibility = catalog?.TomanEnabled == true && !string.IsNullOrEmpty(catalog.Bot) ? Visibility.Visible : Visibility.Collapsed;
            if (!ton && PayTomanBtn.Visibility != Visibility.Visible) StoreFail(Strings.T("No way to pay is on right now."));
        }

        void StoreBack_Click(object sender, RoutedEventArgs e)
        {
            StoreMsg.Text = "";
            if (StoreWait.Visibility == Visibility.Visible) StoreStep(2);
            else StoreStep(1);
        }

        void StoreClose_Click(object sender, RoutedEventArgs e) => StoreSheet.Visibility = Visibility.Collapsed;

        // ================================================================ paying

        async void PayTon_Click(object sender, RoutedEventArgs e)
        {
            if (pipe == null || storePlan == null || storeBusy) return;
            storeBusy = true;
            PayTonBtn.IsEnabled = false;
            StoreMsg.Text = "";
            try
            {
                tonOrder = await pipe.Call<TonOrder>("store_ton", new { plan_id = storePlan.Id, discount = DiscountBox.Text.Trim(), renew = storeRenew });
                if (tonOrder == null || !TonLink.IsMatch(tonOrder.Uri)) throw new InvalidOperationException("bad answer");
                purchaseWaiting = true;
                WaitTitle.Text = Strings.T("Pay exactly this amount with Tonkeeper");
                WaitSub.Text = Strings.T("Your subscription is activated by itself as soon as the payment is on the TON network.");
                TonAmountRow.Text = tonOrder.TonAmount + " TON";
                TonWalletRow.Text = tonOrder.Wallet;
                TonMemoRow.Text = tonOrder.Memo;
                TonRows.Visibility = Visibility.Visible;
                StoreStep(3);
                OpenLink(tonOrder.Uri, TonLink);
            }
            catch (Exception ex)
            {
                StoreFail(StoreError(ex));
            }
            storeBusy = false;
            PayTonBtn.IsEnabled = true;
        }

        async void PayToman_Click(object sender, RoutedEventArgs e)
        {
            if (pipe == null || storePlan == null || storeBusy) return;
            storeBusy = true;
            PayTomanBtn.IsEnabled = false;
            StoreMsg.Text = "";
            try
            {
                var link = (await pipe.Call("store_toman", new { plan_id = storePlan.Id, renew = storeRenew }))?.GetValue<string>() ?? "";
                if (!BotLink.IsMatch(link)) throw new InvalidOperationException("bad answer");
                purchaseWaiting = true;
                WaitTitle.Text = Strings.T("Waiting for the bot to approve your payment");
                WaitSub.Text = Strings.T("Pay and send the receipt in the bot. Once it is approved, your subscription is updated here by itself.");
                TonRows.Visibility = Visibility.Collapsed;
                StoreStep(3);
                OpenLink(link, BotLink);
            }
            catch (Exception ex)
            {
                StoreFail(StoreError(ex));
            }
            storeBusy = false;
            PayTomanBtn.IsEnabled = true;
        }

        /// <summary>Opens only a link that is exactly one of the two allowed shapes (nothing else is ever started).</summary>
        void OpenLink(string link, Regex allowed)
        {
            if (!allowed.IsMatch(link)) return;
            try
            {
                Process.Start(new ProcessStartInfo(link) { UseShellExecute = true });
            }
            catch (Exception)
            {
                // no Tonkeeper on this computer: pay from the phone with the amount, address and memo above
                StoreMsg.SetResourceReference(TextBlock.ForegroundProperty, "Muted");
                StoreMsg.Text = Strings.T("Tonkeeper is not installed here: pay from your phone with the amount, address and memo above.");
            }
        }

        void OpenTon_Click(object sender, RoutedEventArgs e)
        {
            if (tonOrder != null) OpenLink(tonOrder.Uri, TonLink);
        }

        void CopyTonAmount_Click(object sender, RoutedEventArgs e) => CopyText(tonOrder?.TonAmount);
        void CopyTonWallet_Click(object sender, RoutedEventArgs e) => CopyText(tonOrder?.Wallet);
        void CopyTonMemo_Click(object sender, RoutedEventArgs e) => CopyText(tonOrder?.Memo);

        void CopyText(string? s)
        {
            if (string.IsNullOrEmpty(s)) return;
            try
            {
                Clipboard.SetText(s);
                StoreMsg.SetResourceReference(TextBlock.ForegroundProperty, "Muted");
                StoreMsg.Text = Strings.T("Copied");
            }
            catch (Exception ex)
            {
                StoreFail(ex.Message);
            }
        }

        void StoreFail(string text)
        {
            StoreMsg.SetResourceReference(TextBlock.ForegroundProperty, "Danger");
            StoreMsg.Text = text;
        }

        async void CheckPay_Click(object sender, RoutedEventArgs e)
        {
            CheckPayBtn.IsEnabled = false;
            await CheckPurchase(true);
            CheckPayBtn.IsEnabled = true;
        }

        // ================================================================ the purchase waiting

        /// <summary>
        /// Reads the purchase waiting once (the service reads the panel; on «paid» it reads the account and its configs
        /// again and says activated or renewed). manual = the button: say «not yet» too.
        /// </summary>
        async Task CheckPurchase(bool manual)
        {
            if (pipe == null || checking) return;
            checking = true;
            try
            {
                var r = await pipe.Call<CheckResult>("store_check", null, 30000);
                switch (r?.State)
                {
                    case "none":
                        purchaseWaiting = false;
                        break;
                    case "pending":
                        purchaseWaiting = true;
                        if (manual)
                        {
                            StoreMsg.SetResourceReference(TextBlock.ForegroundProperty, "Muted");
                            StoreMsg.Text = Strings.T("Not confirmed yet; it is checked again in a few seconds.");
                        }
                        break;
                    case "paid":
                        purchaseWaiting = false;
                        if (r.Account != null) account = r.Account;
                        StoreSheet.Visibility = Visibility.Collapsed;
                        ShowAccount();
                        ShowDone(r.Change == "renewed");
                        break;
                    case "other_account":
                        purchaseWaiting = false;
                        StoreSheet.Visibility = Visibility.Collapsed;
                        ShowDoneText(Strings.T("Your purchase was approved"), Strings.T("The new subscription code was sent to you in the Telegram bot."));
                        break;
                    case "rejected":
                        purchaseWaiting = false;
                        StoreSheet.Visibility = Visibility.Collapsed;
                        SubMsg.Text = Strings.T("Your Toman payment was not approved; message support to follow up.");
                        break;
                    case "expired":
                        purchaseWaiting = false;
                        if (StoreWait.Visibility == Visibility.Visible) StoreFail(Strings.T("This order has expired; please order again."));
                        break;
                }
            }
            catch (Exception ex)
            {
                if (manual) StoreFail(StoreError(ex));
            }
            checking = false;
        }

        void ShowDone(bool renewed)
        {
            var lines = new System.Collections.Generic.List<string>();
            if (account != null)
            {
                lines.Add(account.LimitGb > 0
                    ? Strings.T("Data left:") + " ⁦" + Num(Math.Max(0, account.LimitGb - account.UsedGb)) + " GB⁩"
                    : Strings.T("Unlimited data"));
                if (account.Expires > 0) lines.Add(Strings.T("Expires:") + " ⁦" + Jalali.DateOnly(account.Expires) + "⁩");
            }
            ShowDoneText(Strings.T(renewed ? "Your subscription has been renewed" : "Your subscription is now active"), string.Join(" · ", lines));
        }

        void ShowDoneText(string title, string sub)
        {
            DoneTitle.Text = title;
            DoneSub.Text = sub;
            DoneSheet.Visibility = Visibility.Visible;
        }

        void DoneClose_Click(object sender, RoutedEventArgs e) => DoneSheet.Visibility = Visibility.Collapsed;

        void BuyNew_Click(object sender, RoutedEventArgs e) => OpenStore(false);

        /// <summary>Screenshots (CI): the store's step 2 with a sample price.</summary>
        void DemoStore()
        {
            catalog = new Catalog { Bot = "kanki_bot", TonEnabled = true, TomanEnabled = true };
            catalog.Plans.Add(new Plan { Id = 12, Name = "VIP", Gb = 100, Days = 30, Users = 2, Toman = 270000 });
            storePlan = catalog.Plans[0];
            storeRenew = true;
            ShowQuote(new Quote { AmountToman = 270000, UsdTomanRate = 100000, TonUsdRate = 3.457, TonAmount = "0.781", TonEnabled = true });
            StoreStep(2);
            StoreSheet.Visibility = Visibility.Visible;
        }

        /// <summary>The service's or the panel's refusal, said simply (StoreUi.kt orderErrorText).</summary>
        static string StoreError(Exception ex)
        {
            var m = ex.Message;
            return Strings.T(m switch
            {
                "invalid_discount_code" => "This discount code is not valid.",
                "sales_closed" => "Sales are closed for now.",
                "bot_unavailable" => "The bot is not available right now; try again a little later.",
                "plan_not_offered" or "unknown_plan" or "plan_required" => "This plan is no longer on sale.",
                "unknown_activation_code" => "The panel does not know this subscription.",
                "busy" => "Please wait…",
                _ when ex is System.IO.IOException or TimeoutException or OperationCanceledException => "The VPN service is not answering; try again.",
                _ => "The request was not done; please try again.",
            });
        }
    }
}
