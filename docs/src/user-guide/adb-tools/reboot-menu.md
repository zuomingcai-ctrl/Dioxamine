# Reboot Menu

The **Reboot Menu** allows you to reboot the target device into various operating modes, put it in short-press standby, wake it from standby, turn the display panel off or on, or completely shut it down without using physical hardware buttons.

## Opening the Reboot Menu

1. Open the **ADB** tab.
2. Under **Built-in Actions**, tap the **Reboot** tile.

---

## Available Reboot Options

| Option | Target Mode | Description |
|---|---|---|
| **Reboot System** | Android OS | Normal reboot back into the Android operating system. |
| **Reboot to Bootloader** | Bootloader (Fastboot) | Restarts the device into hardware Bootloader/Fastboot mode for flashing. |
| **Reboot to Recovery** | Stock / Custom Recovery | Restarts into Android Recovery mode (e.g. Stock Recovery, TWRP, OrangeFox). |
| **Reboot to Fastboot (fastbootd)** | Userspace Fastbootd | Reboots directly into Android 10+ userspace `fastbootd` mode to flash dynamic logical partitions. |
| **Standby** | Sleep / Standby | Short-press standby: puts the device to sleep so it can wake quickly. |
| **Power On** | Wake | Wakes the device from standby, like a short press of the power key. This cannot power on a fully shut-down device, because ADB is unavailable after a complete shutdown. |
| **Turn Screen Off** | Display panel off | Turns off the display panel only. The device stays fully awake, apps keep running, and ADB stays connected. This is different from standby. |
| **Turn Screen On** | Display panel on | Turns the display panel back on after it was turned off. |
| **Shutdown (Power Off)** | Power Off | Safely powers off the target device completely. |

---

## Executing a Reboot

1. Tap on any reboot card (or tap the **Play arrow** on the right side of the card).
2. Dioxamine will display a toast confirming execution (e.g. *"Executing: Reboot to Recovery"*).
3. The target device will immediately begin its reboot sequence.
