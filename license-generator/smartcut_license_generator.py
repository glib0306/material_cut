"""SmartCut License QR Generator (offline, vendor-side tool). Python 3.7 + tkinter.

GUI:  python smartcut_license_generator.py
CLI:  python smartcut_license_generator.py --machine-id BC4F-7D29-91A6-E3F2 --type Professional \
          --to "Customer Ltd" --until 2029-12-31 --out license.png
"""
import argparse
import csv
import datetime
import os
import sys
import tempfile

import qrcode
from PIL import Image, ImageDraw, ImageTk

import license_core as lc

HISTORY = os.path.join(lc.HERE, "out", "issued_licenses.csv")


def make_qr_image(token, box=8):
    qr = qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_M, box_size=box, border=4)
    qr.add_data(token)
    qr.make(fit=True)
    return qr.make_image(fill_color="black", back_color="white").convert("RGB")


def labelled_qr(token, payload):
    """QR code plus a caption, for saving and printing."""
    qr = make_qr_image(token, box=8)
    w, h = qr.size
    out = Image.new("RGB", (w, h + 90), "white")
    out.paste(qr, (0, 0))
    d = ImageDraw.Draw(out)
    lines = [
        "SmartCut license  |  Machine ID %s" % payload["mid"],
        "%s  |  %s  |  valid until %s" % (payload["type"], payload["to"], payload["until"]),
        "License %s  |  issued %s" % (payload["lid"], payload["iat"]),
    ]
    for i, t in enumerate(lines):
        d.text((16, h + 8 + i * 24), t, fill="black")
    return out


def record(payload):
    os.makedirs(os.path.dirname(HISTORY), exist_ok=True)
    new = not os.path.exists(HISTORY)
    with open(HISTORY, "a", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        if new:
            w.writerow(["issued", "license_id", "machine_id", "type", "licensed_to", "valid_until"])
        w.writerow([payload["iat"], payload["lid"], payload["mid"], payload["type"], payload["to"], payload["until"]])


def cli(args):
    key = lc.load_private_key(args.key)
    token, payload = lc.make_token(key, args.machine_id, args.type, args.to, args.until)
    pub = key.public_key()
    state, _ = lc.verify_token(pub, token, payload["mid"])
    if state != "valid":
        raise SystemExit("Self-check failed: %s" % state)
    labelled_qr(token, payload).save(args.out)
    record(payload)
    print(token)
    print("QR saved to", args.out)


def gui(key_path):
    import tkinter as tk
    from tkinter import filedialog, messagebox, ttk

    try:
        key = lc.load_private_key(key_path)
    except FileNotFoundError:
        # The key is never bundled into the exe: ask for it.
        tmp = tk.Tk()
        tmp.withdraw()
        messagebox.showinfo("SmartCut License Generator",
                            "Private key not found:\n%s\n\nChoose smartcut_private.pem (for example from your secure USB stick)." % key_path)
        key_path = filedialog.askopenfilename(title="SmartCut private key", filetypes=[("PEM key", "*.pem"), ("All files", "*.*")])
        tmp.destroy()
        if not key_path:
            return
        try:
            key = lc.load_private_key(key_path)
        except Exception as e:
            tk.Tk().withdraw()
            messagebox.showerror("SmartCut License Generator", "Cannot read this key:\n%s" % e)
            return

    BLUE, BG = "#1565c0", "#f1f6fd"
    root = tk.Tk()
    root.title("SmartCut License QR Generator")
    root.configure(bg=BG)
    root.minsize(900, 560)
    style = ttk.Style(root)
    try:
        style.theme_use("vista")
    except tk.TclError:
        pass
    style.configure("Title.TLabel", font=("Segoe UI", 16, "bold"), background="white", foreground="#0d2550")
    style.configure("Card.TFrame", background="white")
    style.configure("Field.TLabel", font=("Segoe UI", 11), background="white")
    style.configure("Big.TButton", font=("Segoe UI", 12, "bold"), padding=10)

    head = tk.Frame(root, bg=BLUE, height=56)
    head.pack(fill="x")
    tk.Label(head, text="  SmartCut License QR Generator", bg=BLUE, fg="white", font=("Segoe UI", 17, "bold")).pack(side="left", pady=10)
    tk.Label(head, text="offline  ", bg=BLUE, fg="#cfe3ff", font=("Segoe UI", 10)).pack(side="right")

    body = tk.Frame(root, bg=BG)
    body.pack(fill="both", expand=True, padx=16, pady=16)
    left = ttk.Frame(body, style="Card.TFrame", padding=18)
    left.pack(side="left", fill="both", expand=True, padx=(0, 8))
    right = ttk.Frame(body, style="Card.TFrame", padding=18)
    right.pack(side="left", fill="both", expand=True, padx=(8, 0))

    ttk.Label(left, text="Generate License QR", style="Title.TLabel").grid(row=0, column=0, columnspan=2, sticky="w", pady=(0, 14))
    v_mid = tk.StringVar()
    v_type = tk.StringVar(value="Professional")
    v_to = tk.StringVar()
    v_life = tk.BooleanVar(value=False)
    v_until = tk.StringVar(value=(datetime.date.today().replace(year=datetime.date.today().year + 3)).isoformat())

    def row(r, label, widget):
        ttk.Label(left, text=label, style="Field.TLabel").grid(row=r, column=0, sticky="w", pady=7, padx=(0, 12))
        widget.grid(row=r, column=1, sticky="ew", pady=7)

    row(1, "Machine ID", ttk.Entry(left, textvariable=v_mid, font=("Consolas", 13), width=24))
    row(2, "License Type", ttk.Combobox(left, textvariable=v_type, values=lc.LICENSE_TYPES, state="readonly", font=("Segoe UI", 11)))
    row(3, "Licensed To", ttk.Entry(left, textvariable=v_to, font=("Segoe UI", 11)))
    until_frame = tk.Frame(left, bg="white")
    until_entry = ttk.Entry(until_frame, textvariable=v_until, font=("Segoe UI", 11), width=14)
    until_entry.pack(side="left")
    ttk.Checkbutton(until_frame, text="Lifetime", variable=v_life,
                    command=lambda: until_entry.configure(state="disabled" if v_life.get() else "normal")).pack(side="left", padx=10)
    row(4, "Valid Until (YYYY-MM-DD)", until_frame)
    left.columnconfigure(1, weight=1)

    ttk.Label(right, text="License QR Code", style="Title.TLabel").pack(anchor="w")
    qr_label = tk.Label(right, bg="white", text="The QR code appears here.", fg="#64748b", font=("Segoe UI", 11))
    qr_label.pack(expand=True, pady=10)
    token_box = tk.Text(right, height=4, font=("Consolas", 9), wrap="char", relief="solid", bd=1)
    token_box.pack(fill="x")

    state = {"img": None, "token": None, "payload": None, "tk": None}

    def generate():
        try:
            until = "lifetime" if v_life.get() else v_until.get().strip()
            token, payload = lc.make_token(key, v_mid.get(), v_type.get(), v_to.get(), until)
            st, _ = lc.verify_token(key.public_key(), token, payload["mid"])
            if st != "valid":
                raise ValueError("Self-check failed (%s)." % st)
            if until != "lifetime" and until < datetime.date.today().isoformat():
                if not messagebox.askyesno("Expired date", "The valid-until date is in the past. Generate anyway?"):
                    return
        except ValueError as e:
            messagebox.showerror("Cannot generate", str(e))
            return
        img = labelled_qr(token, payload)
        state.update(img=img, token=token, payload=payload)
        disp = img.copy()
        disp.thumbnail((380, 420))
        state["tk"] = ImageTk.PhotoImage(disp)
        qr_label.configure(image=state["tk"], text="")
        token_box.delete("1.0", "end")
        token_box.insert("1.0", token)
        v_mid.set(payload["mid"])
        record(payload)

    def save_png():
        if not state["img"]:
            messagebox.showinfo("Save", "Generate a QR code first.")
            return
        p = state["payload"]
        path = filedialog.asksaveasfilename(defaultextension=".png", filetypes=[("PNG image", "*.png")],
                                            initialfile="SmartCut-license-%s-%s.png" % (p["mid"], p["lid"]))
        if path:
            state["img"].save(path)

    def print_qr():
        if not state["img"]:
            messagebox.showinfo("Print", "Generate a QR code first.")
            return
        path = os.path.join(tempfile.gettempdir(), "smartcut-license-print.png")
        state["img"].save(path)
        try:
            os.startfile(path, "print")  # Windows: default image printer dialog
        except (AttributeError, OSError) as e:
            messagebox.showerror("Print", "Printing is not available: %s\nSaved to %s" % (e, path))

    def copy_token():
        if state["token"]:
            root.clipboard_clear()
            root.clipboard_append(state["token"])

    ttk.Button(left, text="Generate QR Code", style="Big.TButton", command=generate).grid(row=5, column=0, columnspan=2, sticky="ew", pady=(18, 8))
    btns = tk.Frame(left, bg="white")
    btns.grid(row=6, column=0, columnspan=2, sticky="ew")
    ttk.Button(btns, text="Save QR (PNG)", command=save_png).pack(side="left", expand=True, fill="x", padx=(0, 4))
    ttk.Button(btns, text="Print", command=print_qr).pack(side="left", expand=True, fill="x", padx=4)
    ttk.Button(btns, text="Copy code", command=copy_token).pack(side="left", expand=True, fill="x", padx=(4, 0))
    ttk.Label(left, text="Issued licenses are logged in out/issued_licenses.csv.\nKeep keys/smartcut_private.pem secret.",
              style="Field.TLabel", foreground="#64748b").grid(row=7, column=0, columnspan=2, sticky="w", pady=(16, 0))
    root.mainloop()


def _attach_console():
    """The windowed exe has no stdout; in CLI mode print to the console it was started from."""
    if sys.stdout is not None or os.name != "nt":
        return
    try:
        import ctypes
        if ctypes.windll.kernel32.AttachConsole(-1):
            sys.stdout = open("CONOUT$", "w")
            sys.stderr = sys.stdout
    except Exception:
        pass


def main():
    _attach_console()
    ap = argparse.ArgumentParser(description="SmartCut License QR Generator")
    ap.add_argument("--key", default=lc.DEFAULT_PRIVATE_KEY, help="private key PEM")
    ap.add_argument("--machine-id")
    ap.add_argument("--type", default="Professional", choices=lc.LICENSE_TYPES)
    ap.add_argument("--to", help="licensee name")
    ap.add_argument("--until", default="lifetime", help="YYYY-MM-DD or lifetime")
    ap.add_argument("--out", default="license.png")
    args = ap.parse_args()
    if args.machine_id:
        if not args.to:
            ap.error("--to is required with --machine-id")
        cli(args)
    else:
        gui(args.key)


if __name__ == "__main__":
    sys.exit(main())
