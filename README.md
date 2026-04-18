# CANCap

> [!WARNING]  
> The CAN bus is a safety critical network. Connecting things to it, shorting it, or otherwise fucking around with it could cause unpredictable and/or unsafe behavior.
> 
> Only use this app on a real car if you know what you're doing and understand the risks involved.

![Screenshot.png](Screenshot.png)

This is an Android app for capturing CAN bus traffic. I built it as I want to do some CAN bus reverse engineering on my car, and doing it with a laptop is less convenient than with a small phone.

## Usage requirements

You need to use a USB CAN bus adapter which uses the `slcan` protocol, which tunnels CAN traffic over a USB serial port (a.k.a. COM port). Unfortunately, Android doesn't build support for SocketCAN-based adapters.

## AI Disclaimer

This entire app has been vibe-coded using OpenAI Codex, and likely has bugs/dumb design decisions. I have not tested it extensively. Use at your own risk
