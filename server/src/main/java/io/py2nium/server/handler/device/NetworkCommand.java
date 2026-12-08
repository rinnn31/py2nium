/*
* Apache 2.0 License
*
* Licensed under the Apache License, Version 2.0 (the "License");
* you may not use this file except in compliance with the License.
* You may obtain a copy of the License at
*
*   http://www.apache.org/licenses/LICENSE-2.0
*
* Unless required by applicable law or agreed to in writing, software
* distributed under the License is distributed on an "AS IS" BASIS,
* WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
* See the License for the specific language governing permissions and
* limitations under the License.
*/


package io.py2nium.server.handler.device;

import static io.py2nium.server.utils.ModelConverter.toModelAndValidate;

import io.netty.handler.codec.http.HttpMethod;
import io.py2nium.server.handler.CommandHandler;
import io.py2nium.server.http.HttpReq;
import io.py2nium.server.http.Py2niumResponse;
import io.py2nium.server.model.api.NetworkModel;
import io.py2nium.server.utils.StringUtils;
import io.py2nium.server.utils.service.WrappedNetworkManager;

public class NetworkCommand extends CommandHandler {
    public NetworkCommand(String uri, HttpMethod method) {
        super(uri, method);
    }

    @Override
    protected Py2niumResponse handle(HttpReq request) {
        NetworkModel model = toModelAndValidate(request.getBody(), NetworkModel.class);

        try {
            if(model.action.equals(NetworkModel.ACTION_QUERY)) {
                boolean res = false;
                switch (model.networkType) {
                    case NetworkModel.WIFI:
                        res = WrappedNetworkManager.isWifiEnabled();
                        break;
                    case NetworkModel.MOBILE_DATA:
                        res = WrappedNetworkManager.isMobileDataEnabled();
                        break;
                    case NetworkModel.AIRPLANE:
                        res = WrappedNetworkManager.isAirplaneModeEnabled();
                        break;
                }
                return Py2niumResponse.success(res);
            } else {
                switch (model.networkType) {
                    case NetworkModel.WIFI:
                        boolean operationResult = WrappedNetworkManager.setWifiEnabled(model.enabled);
                        if (operationResult && model.enabled && !StringUtils.isNullOrEmpty(model.wifiSsid)) {
                            operationResult = WrappedNetworkManager.connectWifi(model.wifiSsid, model.wifiPassword);
                        }
                        return Py2niumResponse.success(operationResult);

                    case NetworkModel.AIRPLANE:
                        return Py2niumResponse.success(WrappedNetworkManager.toggleAirplaneMode(model.enabled));

                    case NetworkModel.MOBILE_DATA:
                        return Py2niumResponse.success(WrappedNetworkManager.toggleMobileData(model.enabled));
                    default:
                        return Py2niumResponse.success(null);
                }
            }
        } catch (Exception e) {
            return Py2niumResponse.error(e);
        }
    }

}
