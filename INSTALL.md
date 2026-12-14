# Installing m65kio

<!-- Keep this file up to date with dist/install.sh, dist/uninstall.sh and
     tools/install-templates.sh: every file install.sh puts down must be in the tree below
     (CI checks that each one's name appears here: tools/check-install-doc.sh). -->

```sh
tar xzf m65kio-VERSION-linux-amd64.tar.gz
cd m65kio-VERSION-linux-amd64
./install.sh                # or ./install.sh --templates: also "Create New" disk images
```

`install.sh` is a short shell script; read it first if you like. It needs KDE Plasma 6
(KF6 KIO) and runs as you, not as root (it refuses root).

## What it needs

- KDE Plasma 6 / KDE Frameworks 6, Qt 6. Nothing else: no Java, no m65fs, no m65 command line
  tools. `libm65fs.so` is m65fs compiled with GraalVM into a self-contained native library; it
  needs only `libc` and `libz`.
- No network access while installing. m65kio talks to a MEGA65 only when you open an `m65:` URL.

## What gets installed

Everything goes into your home folder; nothing outside it is touched, nothing runs in the
background.

```
~
├── .local/
│   ├── lib64/plugins/kf6/
│   │   ├── kio/
│   │   │   ├── kio_m65.so                         # KIO worker: m65:, d64: … d82:, hdd: (C++)
│   │   │   └── m65kio/
│   │   │       └── libm65fs.so                    # m65fs as a GraalVM native image (~20 MB)
│   │   └── kfilemetadata/
│   │       └── kfilemetadata_m65kio_cbmdisk.so    # disk name / blocks free in tooltips
│   ├── libexec/m65kio/                            # helpers the right-click entries call
│   │   ├── m65kio-open-image                      # sh: "Open … disk image as folder"
│   │   ├── m65kio-edit-as                         # sh: "Edit as BASIC / PETSCII text"
│   │   ├── m65kio-header                          # program: "Edit disk name and ID" dialog
│   │   └── m65kio-reorder                         # program: "Reorder directory" dialog
│   └── share/
│       ├── kio/servicemenus/                      # Dolphin's right-click entries
│       │   ├── m65kio-open-d64.desktop
│       │   ├── m65kio-open-d71.desktop
│       │   ├── m65kio-open-d81.desktop
│       │   ├── m65kio-open-d80.desktop
│       │   ├── m65kio-open-d82.desktop
│       │   ├── m65kio-open-hdd.desktop            # PC hard disk images (*.img, *.hdd)
│       │   ├── m65kio-open-floppy.desktop         # PC floppy images (*.img)
│       │   ├── m65kio-image-folder.desktop        # disk name, reorder: images on the card
│       │   ├── m65kio-image-folder-local.desktop  # the same for images on this computer
│       │   ├── m65kio-edit-basic.desktop
│       │   └── m65kio-edit-text.desktop
│       ├── icons/hicolor/scalable/mimetypes/
│       │   ├── application-x-mega65-rom.svg       # icon of ROM images (*.rom): a chip
│       │   └── application-x-cbm-basic.svg        # icon of BASIC programs: a listing
│       ├── mime/packages/
│       │   └── m65kio-mime.xml                    # MIME types D64 … D82 ("C1581 floppy image"), icons
│       └── m65kio/
│           ├── installed-files                    # the list of installed files, for uninstall.sh
│           └── uninstall.sh
├── .config/environment.d/
│   └── m65kio.conf                                # QT_PLUGIN_PATH=~/.local/lib64/plugins:<Qt's own>
└── Templates/                                     # only with --templates
    ├── D64 disk image.desktop … D82 disk image.desktop   # "Create New" entries
    └── .source/
        └── new disk.d64 … new disk.d82            # empty, formatted when first opened
```

- `m65kio.conf` makes KDE programs find the worker in `~/.local`. It takes effect after logging
  out and in again; until then `QT_PLUGIN_PATH=~/.local/lib64/plugins dolphin m65:/`. It is
  written only if it doesn't exist yet.
- After installing the MIME types, `update-mime-database` (if present) rebuilds its cache in
  `~/.local/share/mime/`. Those generated files are not in `installed-files`.
- `Templates/` is the folder `xdg-user-dir TEMPLATES` names (usually `~/Templates`). Existing
  templates are never overwritten. `share/install-templates.sh` in the archive adds them later,
  or only some: `share/install-templates.sh d81`.

## Updating

Run `./install.sh` from the newer archive. It first removes the installed version (as
`uninstall.sh` does, but keeping `m65kio.conf`), then installs the new one.

## Uninstalling

```sh
~/.local/share/m65kio/uninstall.sh
```

It deletes every file listed in `installed-files`, directories left empty by that, and
`m65kio.conf` (only if install.sh wrote it), and updates the MIME database. Templates in
`~/Templates` stay: delete them yourself if you don't want them.
