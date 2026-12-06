plugins {
  id("com.android.asset-pack")
}

assetPack {
  packName = "smollm2_model"
  dynamicDelivery {
    deliveryType = "install-time"
  }
}
