package com.pixel.fmradio;

interface IFMTransmitterServiceCallbacks
{
   void onEnabled();
   void onDisabled();
   void onRadioReset();
   void onTuneStatusChanged();
   void onMetaDataChanged();
   void onPSInfoSent();
   void onRTInfoSent();
   void onReconfigured();
}

