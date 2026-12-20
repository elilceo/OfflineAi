plugins {
    id("com.android.asset-pack")
}

assetPack {
    packName.set("ai_base_model")
    dynamicDelivery {
        deliveryType.set("install-time")
    }
}
